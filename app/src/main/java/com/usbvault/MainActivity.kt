package com.usbvault

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.widget.*
import android.util.Base64
import java.io.*
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.CipherOutputStream
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class MainActivity : Activity() {

    private lateinit var status: TextView

    private val prefs by lazy {
        getSharedPreferences("vault", MODE_PRIVATE)
    }

    private val keyFile = "USB_VAULT_KEY.dat"
    private val magic = "UVLT1".toByteArray(Charsets.UTF_8)

    private val SELECT_USB = 100
    private val SELECT_MEDIA = 101
    private val SELECT_ENCRYPTED = 102
    private val CREATE_OUTPUT = 103

    private var selectedEncryptedUri: Uri? = null
    private var pendingName = "restored_media"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this)
        layout.orientation = LinearLayout.VERTICAL
        layout.setPadding(32, 50, 32, 32)

        val title = TextView(this)
        title.text = "Private Media Vault"
        title.textSize = 26f

        status = TextView(this)
        status.text = "Connect your USB pendrive."
        status.textSize = 16f

        val usbButton = Button(this)
        usbButton.text = "SELECT USB PENDRIVE"
        usbButton.setOnClickListener {
            selectUSB()
        }

        val registerButton = Button(this)
        registerButton.text = "REGISTER / RESET USB KEY"
        registerButton.setOnClickListener {
            registerButtonAction()
        }

        val encryptButton = Button(this)
        encryptButton.text = "ENCRYPT PHOTOS / VIDEOS"
        encryptButton.setOnClickListener {
            startEncryption()
        }

        val decryptButton = Button(this)
        decryptButton.text = "DECRYPT MEDIA"
        decryptButton.setOnClickListener {
            startDecryption()
        }

        layout.addView(title)
        layout.addView(status)
        layout.addView(usbButton)
        layout.addView(registerButton)
        layout.addView(encryptButton)
        layout.addView(decryptButton)

        val scroll = ScrollView(this)
        scroll.addView(layout)
        setContentView(scroll)

        val saved = prefs.getString("usb_uri", null)

        if (saved != null) {
            try {
                verifyKey(Uri.parse(saved))
                status.text = "USB passkey verified successfully!"
            } catch (e: Exception) {
                status.text =
                    "USB not verified: ${e.message}. Register a new key if appropriate."
            }
        }
    }

    private fun selectUSB() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
            )
        }

        startActivityForResult(intent, SELECT_USB)
    }

    override fun onActivityResult(
        requestCode: Int,
        resultCode: Int,
        data: Intent?
    ) {
        super.onActivityResult(requestCode, resultCode, data)

        if (resultCode != RESULT_OK || data == null) return

        try {
            when (requestCode) {

                SELECT_USB -> {
                    val uri = data.data
                        ?: throw Exception("USB folder not selected.")

                    val flags = data.flags and (
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    )

                    contentResolver.takePersistableUriPermission(
                        uri, flags
                    )

                    prefs.edit()
                        .putString("usb_uri", uri.toString())
                        .commit()

                    try {
                        verifyKey(uri)
                        status.text =
                            "USB passkey verified successfully!"
                    } catch (e: Exception) {
                        status.text =
                            "USB selected. ${e.message}. Register a new key if needed."
                    }
                }

                SELECT_MEDIA -> {
                    val uri = data.data
                        ?: throw Exception("Media not selected.")

                    chooseStorage(uri)
                }

                SELECT_ENCRYPTED -> {
                    val uri = data.data
                        ?: throw Exception("Encrypted file not selected.")

                    prepareDecryption(uri)
                }

                CREATE_OUTPUT -> {
                    val uri = data.data
                        ?: throw Exception("Output location not selected.")

                    decryptTo(uri)
                }
            }

        } catch (e: Exception) {
            status.text = "Error: ${e.message}"
        }
    }

    private fun registerButtonAction() {

        val saved = prefs.getString("usb_uri", null)

        if (saved == null) {
            status.text = "Select your USB pendrive first."
            return
        }

        AlertDialog.Builder(this)
            .setTitle("Register New USB Key")
            .setMessage(
                "This replaces the existing USB key and registration. " +
                "Old encrypted files may become permanently unrecoverable. " +
                "Continue only if you accept this."
            )
            .setPositiveButton("REGISTER") { _, _ ->
                try {
                    registerNewKey(Uri.parse(saved))
                } catch (e: Exception) {
                    status.text =
                        "Registration error: ${e.message}"
                }
            }
            .setNegativeButton("CANCEL", null)
            .show()
    }

    private fun registerNewKey(treeUri: Uri) {

        val hasPermission =
            contentResolver.persistedUriPermissions.any {
                it.uri == treeUri &&
                it.isWritePermission &&
                it.isReadPermission
            }

        if (!hasPermission) {
            throw Exception("USB read/write permission unavailable.")
        }

        val rootId =
            DocumentsContract.getTreeDocumentId(treeUri)

        val childrenUri =
            DocumentsContract.buildChildDocumentsUriUsingTree(
                treeUri, rootId
            )

        var oldKeyUri: Uri? = null

        contentResolver.query(
            childrenUri,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME
            ),
            null,
            null,
            null
        )?.use { cursor ->

            while (cursor.moveToNext()) {

                val name = cursor.getString(
                    cursor.getColumnIndexOrThrow(
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME
                    )
                )

                if (name == keyFile) {

                    val id = cursor.getString(
                        cursor.getColumnIndexOrThrow(
                            DocumentsContract.Document.COLUMN_DOCUMENT_ID
                        )
                    )

                    oldKeyUri =
                        DocumentsContract.buildDocumentUriUsingTree(
                            treeUri, id
                        )

                    break
                }
            }
        } ?: throw Exception("Cannot read USB folder.")

        // Remove old key if present.

        if (oldKeyUri != null) {
            val deleted = DocumentsContract.deleteDocument(
                contentResolver,
                oldKeyUri!!
            )

            if (!deleted) {
                throw Exception("Cannot replace old USB key.")
            }
        }

        // Generate a new 256-bit key.

        val newKey = ByteArray(32)
        SecureRandom().nextBytes(newKey)

        val encoded = Base64.encodeToString(
            newKey,
            Base64.NO_WRAP
        )

        // Create key file on USB.

        val newUri = DocumentsContract.createDocument(
            contentResolver,
            DocumentsContract.buildDocumentUriUsingTree(
                treeUri, rootId
            ),
            "application/octet-stream",
            keyFile
        ) ?: throw Exception("Cannot create USB key file.")

        contentResolver.openOutputStream(newUri, "w")?.use {
            it.write(encoded.toByteArray(Charsets.UTF_8))
            it.flush()
        } ?: throw Exception("Cannot write USB key.")

        // Register SHA-256 hash on phone.

        val hash = MessageDigest.getInstance("SHA-256")
            .digest(newKey)

        val saved = prefs.edit()
            .putString(
                "key_hash",
                Base64.encodeToString(hash, Base64.NO_WRAP)
            )
            .putString("usb_uri", treeUri.toString())
            .commit()

        if (!saved) {
            throw Exception("Cannot save key registration on phone.")
        }

        status.text =
            "NEW USB PASSKEY REGISTERED SUCCESSFULLY!"
    }

    private fun verifyKey(treeUri: Uri): ByteArray {

        val hasPermission =
            contentResolver.persistedUriPermissions.any {
                it.uri == treeUri && it.isReadPermission
            }

        if (!hasPermission) {
            throw Exception("USB permission unavailable.")
        }

        val rootId =
            DocumentsContract.getTreeDocumentId(treeUri)

        val childrenUri =
            DocumentsContract.buildChildDocumentsUriUsingTree(
                treeUri, rootId
            )

        var keyUri: Uri? = null

        contentResolver.query(
            childrenUri,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME
            ),
            null,
            null,
            null
        )?.use { cursor ->

            while (cursor.moveToNext()) {

                val name = cursor.getString(
                    cursor.getColumnIndexOrThrow(
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME
                    )
                )

                if (name == keyFile) {

                    val id = cursor.getString(
                        cursor.getColumnIndexOrThrow(
                            DocumentsContract.Document.COLUMN_DOCUMENT_ID
                        )
                    )

                    keyUri =
                        DocumentsContract.buildDocumentUriUsingTree(
                            treeUri, id
                        )

                    break
                }
            }
        } ?: throw Exception("Cannot read USB folder.")

        val uri = keyUri
            ?: throw Exception("USB key file missing.")

        val encoded = contentResolver.openInputStream(uri)?.use {
            it.bufferedReader().readText()
        } ?: throw Exception("Cannot read USB key.")

        val key = try {
            Base64.decode(encoded.trim(), Base64.DEFAULT)
        } catch (e: Exception) {
            throw Exception("USB key file is damaged.")
        }

        if (key.size != 32) {
            throw Exception("Invalid USB key.")
        }

        val hash = MessageDigest.getInstance("SHA-256")
            .digest(key)

        val savedHash = prefs.getString("key_hash", null)
            ?: throw Exception("Key registration missing.")

        val expected = Base64.decode(
            savedHash,
            Base64.DEFAULT
        )

        if (!MessageDigest.isEqual(hash, expected)) {
            throw Exception("Incorrect USB key.")
        }

        return key
    }

    private fun requireKey(): ByteArray {

        val saved = prefs.getString("usb_uri", null)
            ?: throw Exception("Select USB pendrive first.")

        return verifyKey(Uri.parse(saved))
    }

    private fun startEncryption() {

        try {
            requireKey()

            val intent =
                Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"

                    putExtra(
                        Intent.EXTRA_MIME_TYPES,
                        arrayOf("image/*", "video/*")
                    )
                }

            startActivityForResult(intent, SELECT_MEDIA)

        } catch (e: Exception) {
            status.text = "USB error: ${e.message}"
        }
    }

    private fun chooseStorage(mediaUri: Uri) {

        val options = arrayOf(
            "Phone private storage",
            "USB pendrive"
        )

        AlertDialog.Builder(this)
            .setTitle("Choose encrypted storage")
            .setItems(options) { _, choice ->

                try {

                    val key = requireKey()
                    val name = getFileName(mediaUri) + ".uvault"

                    if (choice == 0) {

                        val folder =
                            File(filesDir, "EncryptedVault")

                        if (!folder.exists() && !folder.mkdirs()) {
                            throw Exception(
                                "Cannot create private folder."
                            )
                        }

                        val output = File(folder, name)

                        contentResolver.openInputStream(mediaUri)?.use { input ->

                            FileOutputStream(output).use { out ->
                                encryptStream(input, out, key)
                            }

                        } ?: throw Exception("Cannot read media.")

                        status.text =
                            "Encrypted and saved in phone private storage."

                    } else {

                        val tree = Uri.parse(
                            prefs.getString("usb_uri", null)
                                ?: throw Exception("USB not selected.")
                        )

                        val rootId =
                            DocumentsContract.getTreeDocumentId(tree)

                        val outputUri =
                            DocumentsContract.createDocument(
                                contentResolver,
                                DocumentsContract.buildDocumentUriUsingTree(
                                    tree, rootId
                                ),
                                "application/octet-stream",
                                name
                            ) ?: throw Exception("Cannot create USB file.")

                        contentResolver.openInputStream(mediaUri)?.use { input ->

                            contentResolver.openOutputStream(
                                outputUri, "w"
                            )?.use { out ->
                                encryptStream(input, out, key)
                            } ?: throw Exception("Cannot write to USB.")

                        } ?: throw Exception("Cannot read media.")

                        status.text =
                            "Encrypted and saved on USB pendrive."
                    }

                } catch (e: Exception) {
                    status.text =
                        "Encryption error: ${e.message}"
                }
            }
            .setNegativeButton("CANCEL", null)
            .show()
    }

    private fun encryptStream(
        input: InputStream,
        output: OutputStream,
        key: ByteArray
    ) {

        val nonce = ByteArray(12)
        SecureRandom().nextBytes(nonce)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")

        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(128, nonce)
        )

        output.write(magic)
        output.write(nonce)

        CipherOutputStream(output, cipher).use { encrypted ->
            input.copyTo(encrypted)
        }
    }

    private fun startDecryption() {

        try {
            requireKey()

            val intent =
                Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                }

            startActivityForResult(intent, SELECT_ENCRYPTED)

        } catch (e: Exception) {
            status.text = "USB error: ${e.message}"
        }
    }

    private fun prepareDecryption(uri: Uri) {

        requireKey()

        selectedEncryptedUri = uri

        val name = getFileName(uri)

        pendingName = if (name.endsWith(".uvault")) {
            name.removeSuffix(".uvault")
        } else {
            "restored_media"
        }

        val intent =
            Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(Intent.EXTRA_TITLE, pendingName)
            }

        startActivityForResult(intent, CREATE_OUTPUT)
    }

    private fun decryptTo(outputUri: Uri) {

        val key = requireKey()

        val inputUri = selectedEncryptedUri
            ?: throw Exception("Encrypted file not selected.")

        val temp = File(cacheDir, "vault_restore.tmp")

        try {

            contentResolver.openInputStream(inputUri)?.use { input ->

                val header = ByteArray(17)
                var offset = 0

                while (offset < header.size) {

                    val count = input.read(
                        header,
                        offset,
                        header.size - offset
                    )

                    if (count < 0) {
                        throw Exception("Incomplete encrypted file.")
                    }

                    offset += count
                }

                if (!header.copyOfRange(0, 5).contentEquals(magic)) {
                    throw Exception("Invalid encrypted file.")
                }

                val nonce = header.copyOfRange(5, 17)

                val cipher =
                    Cipher.getInstance("AES/GCM/NoPadding")

                cipher.init(
                    Cipher.DECRYPT_MODE,
                    SecretKeySpec(key, "AES"),
                    GCMParameterSpec(128, nonce)
                )

                CipherInputStream(input, cipher).use { decrypted ->

                    FileOutputStream(temp).use { out ->
                        decrypted.copyTo(out)
                    }
                }

            } ?: throw Exception("Cannot read encrypted file.")

            contentResolver.openOutputStream(
                outputUri, "w"
            )?.use { out ->

                FileInputStream(temp).use { input ->
                    input.copyTo(out)
                }

            } ?: throw Exception("Cannot save decrypted media.")

            status.text = "Media decrypted successfully!"

        } catch (e: Exception) {

            status.text =
                "Decryption failed: ${e.message}"

            throw e

        } finally {
            temp.delete()
        }
    }

    private fun getFileName(uri: Uri): String {

        var name = "private_media"

        contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null
        )?.use { cursor ->

            if (cursor.moveToFirst()) {
                name
