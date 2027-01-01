
package com.usbvault

import android.app.Activity
import android.os.Bundle
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.widget.*
import android.app.AlertDialog
import android.util.Base64
import java.io.*
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.CipherOutputStream
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import java.security.SecureRandom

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

    private var activeKey: ByteArray? = null
    private var pendingName = "restored_media"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this)
        layout.orientation = LinearLayout.VERTICAL
        layout.setPadding(32, 50, 32, 32)

        val title = TextView(this)
        title.text = "USB Vault"
        title.textSize = 28f

        status = TextView(this)
        status.text = "Connect and select your USB pendrive."

        val usbButton = Button(this)
        usbButton.text = "Select USB Pendrive"
        usbButton.setOnClickListener { selectUSB() }

        val encryptButton = Button(this)
        encryptButton.text = "Encrypt Photos / Videos"
        encryptButton.setOnClickListener { startEncryption() }

        val decryptButton = Button(this)
        decryptButton.text = "Decrypt Media"
        decryptButton.setOnClickListener { startDecryption() }

        layout.addView(title)
        layout.addView(status)
        layout.addView(usbButton)
        layout.addView(encryptButton)
        layout.addView(decryptButton)

        setContentView(layout)

        val saved = prefs.getString("usb_uri", null)
        if (saved != null) {
            try {
                val uri = Uri.parse(saved)
                activeKey = verifyKey(uri)
                status.text = "USB passkey verified successfully!"
            } catch (e: Exception) {
                status.text = "USB unavailable. Select your pendrive."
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
                    val uri = data.data ?: throw Exception("No USB folder selected.")

                    val flags = data.flags and (
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    )

                    contentResolver.takePersistableUriPermission(uri, flags)

                    prefs.edit().putString("usb_uri", uri.toString()).commit()

                    activeKey = verifyKey(uri)
                    status.text = "USB passkey verified successfully!"
                }

                SELECT_MEDIA -> {
                    val uri = data.data ?: return
                    chooseStorage(uri)
                }

                SELECT_ENCRYPTED -> {
                    val uri = data.data ?: return
                    prepareDecryption(uri)
                }

                CREATE_OUTPUT -> {
                    val uri = data.data ?: return
                    decryptTo(uri)
                }
            }
        } catch (e: Exception) {
            status.text = "Error: ${e.message}"
        }
    }

    private fun verifyKey(treeUri: Uri): ByteArray {

        val permissions = contentResolver.persistedUriPermissions

        if (permissions.none {
                it.uri == treeUri && it.isReadPermission
            }) {
            throw Exception("USB permission unavailable.")
        }

        val documentId =
            DocumentsContract.getTreeDocumentId(treeUri)

        val childrenUri =
            DocumentsContract.buildChildDocumentsUriUsingTree(
                treeUri, documentId
            )

        var keyUri: Uri? = null

        contentResolver.query(
            childrenUri,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME
            ),
            null, null, null
        )?.use { cursor ->

            val idIndex = cursor.getColumnIndexOrThrow(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID
            )

            val nameIndex = cursor.getColumnIndexOrThrow(
                DocumentsContract.Document.COLUMN_DISPLAY_NAME
            )

            while (cursor.moveToNext()) {
                if (cursor.getString(nameIndex) == keyFile) {
                    keyUri = DocumentsContract.buildDocumentUriUsingTree(
                        treeUri,
                        cursor.getString(idIndex)
                    )
                    break
                }
            }
        } ?: throw Exception("Cannot read USB folder.")

        val uri = keyUri ?: throw Exception("USB key file missing.")

        val encoded = contentResolver.openInputStream(uri)?.use {
            it.bufferedReader().readText()
        } ?: throw Exception("Cannot read USB key.")

        val key = Base64.decode(encoded.trim(), Base64.DEFAULT)

        if (key.size != 32) {
            throw Exception("Invalid USB key.")
        }

        val hash = MessageDigest.getInstance("SHA-256").digest(key)

        val savedHash = prefs.getString("key_hash", null)
            ?: throw Exception("Key registration missing.")

        val expected = Base64.decode(savedHash, Base64.DEFAULT)

        if (!MessageDigest.isEqual(hash, expected)) {
            throw Exception("Incorrect USB key.")
        }

        return key
    }

    private fun requireKey(): ByteArray {
        val uri = prefs.getString("usb_uri", null)
            ?: throw Exception("Select your USB pendrive first.")

        val key = verifyKey(Uri.parse(uri))
        activeKey = key
        return key
    }

    private fun startEncryption() {
        try {
            requireKey()

            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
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

                    if (choice == 0) {
                        val folder = File(filesDir, "EncryptedVault")
                        if (!folder.exists() && !folder.mkdirs()) {
                            throw Exception("Cannot create private folder.")
                        }

                        val name = getFileName(mediaUri) + ".uvault"
                        val output = File(folder, name)

                        contentResolver.openInputStream(mediaUri)?.use { input ->
                            FileOutputStream(output).use { out ->
                                encryptStream(input, out, key)
                            }
                        } ?: throw Exception("Cannot read selected media.")

                        status.text = "Encrypted and saved in phone private storage."

                    } else {
                        val tree = prefs.getString("usb_uri", null)
                            ?: throw Exception("USB not selected.")

                        val root = Uri.parse(tree)
                        val name = getFileName(mediaUri) + ".uvault"

                        val outputUri = DocumentsContract.createDocument(
                            contentResolver,
                            DocumentsContract.buildDocumentUriUsingTree(
                                root,
                                DocumentsContract.getTreeDocumentId(root)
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
                        } ?: throw Exception("Cannot read selected media.")

                        status.text = "Encrypted and saved on USB pendrive."
                    }

                } catch (e: Exception) {
                    status.text = "Encryption error: ${e.message}"
                }
            }
            .setNegativeButton("Cancel", null)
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

            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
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

        val name = getFileName(uri)
        pendingName = if (name.endsWith(".uvault")) {
            name.removeSuffix(".uvault")
        } else {
            "restored_media"
        }

        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/octet-stream"
            putExtra(Intent.EXTRA_TITLE, pendingName)
        }

        startActivityForResult(intent, CREATE_OUTPUT)

        selectedEncryptedUri = uri
    }

    private var selectedEncryptedUri: Uri? = null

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
                    val count = input.read(header, offset, header.size - offset)
                    if (count < 0) throw Exception("Incomplete encrypted file.")
                    offset += count
                }

                if (!header.copyOfRange(0, 5).contentEquals(magic)) {
                    throw Exception("Invalid encrypted file.")
                }

                val nonce = header.copyOfRange(5, 17)

                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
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

            contentResolver.openOutputStream(outputUri, "w")?.use { out ->
                FileInputStream(temp).use { input ->
                    input.copyTo(out)
                }
            } ?: throw Exception("Cannot save decrypted media.")

            status.text = "Media decrypted successfully!"

        } finally {
            temp.delete()
        }
    }

    private fun getFileName(uri: Uri): String {
        var name = "private_media"

        contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null, null, null
        )?.use {
            if (it.moveToFirst()) {
                name = it.getString(0) ?: name
            }
        }

        return name
    }
}
