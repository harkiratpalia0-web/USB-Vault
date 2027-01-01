
package com.usbvault

import android.app.Activity
import android.os.Bundle
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.widget.*
import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom

class MainActivity : Activity() {

    private lateinit var status: TextView

    private val requestCode = 100
    private val keyFile = "USB_VAULT_KEY.dat"

    private val prefs by lazy {
        getSharedPreferences("vault", MODE_PRIVATE)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this)
        layout.orientation = LinearLayout.VERTICAL
        layout.setPadding(32, 60, 32, 32)

        val title = TextView(this)
        title.text = "USB Vault"
        title.textSize = 28f

        status = TextView(this)
        status.text = "Checking USB pendrive..."

        val button = Button(this)
        button.text = "Select USB Pendrive"

        button.setOnClickListener {
            selectUSB()
        }

        layout.addView(title)
        layout.addView(status)
        layout.addView(button)

        setContentView(layout)

        val savedUri = prefs.getString("usb_uri", null)

        if (savedUri != null) {
            try {
                val uri = Uri.parse(savedUri)

                val permissionExists =
                    contentResolver.persistedUriPermissions.any {
                        it.uri == uri && it.isReadPermission
                    }

                if (!permissionExists) {
                    status.text =
                        "USB permission expired. Select your pendrive again."
                } else {
                    verifyOrCreateKey(uri)
                }

            } catch (e: Exception) {
                status.text =
                    "USB unavailable. Connect your pendrive and select it again."
            }
        } else {
            status.text = "Connect your USB pendrive."
        }
    }

    private fun selectUSB() {
        try {
            val intent = Intent(
                Intent.ACTION_OPEN_DOCUMENT_TREE
            ).apply {
                addFlags(
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
                )
            }

            startActivityForResult(intent, requestCode)

        } catch (e: Exception) {
            status.text = "USB error: ${e.message}"
        }
    }

    override fun onActivityResult(
        requestCode: Int,
        resultCode: Int,
        data: Intent?
    ) {
        super.onActivityResult(requestCode, resultCode, data)

        if (requestCode != this.requestCode) return

        if (resultCode != RESULT_OK) {
            status.text = "USB selection cancelled."
            return
        }

        val resultIntent = data
        val uri = resultIntent?.data

        if (uri == null) {
            status.text = "USB error: No folder selected."
            return
        }

        try {
            val flags = resultIntent.flags and (
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )

            if (flags and Intent.FLAG_GRANT_READ_URI_PERMISSION == 0) {
                throw Exception("USB read permission not granted.")
            }

            contentResolver.takePersistableUriPermission(
                uri,
                flags
            )

            val saved = prefs.edit()
                .putString("usb_uri", uri.toString())
                .commit()

            if (!saved) {
                throw Exception("Could not save USB selection.")
            }

            status.text = "USB selected. Checking passkey..."

            verifyOrCreateKey(uri)

        } catch (e: Exception) {
            status.text = "USB error: ${e.message}"
        }
    }

    private fun verifyOrCreateKey(treeUri: Uri) {

        val resolver = contentResolver

        val treeDocumentId =
            DocumentsContract.getTreeDocumentId(treeUri)

        val childrenUri =
            DocumentsContract.buildChildDocumentsUriUsingTree(
                treeUri,
                treeDocumentId
            )

        val parentDocumentUri =
            DocumentsContract.buildDocumentUriUsingTree(
                treeUri,
                treeDocumentId
            )

        var keyUri: Uri? = null

        val cursor = resolver.query(
            childrenUri,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME
            ),
            null,
            null,
            null
        ) ?: throw Exception("Cannot read USB folder.")

        cursor.use {
            val idIndex = it.getColumnIndexOrThrow(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID
            )

            val nameIndex = it.getColumnIndexOrThrow(
                DocumentsContract.Document.COLUMN_DISPLAY_NAME
            )

            while (it.moveToNext()) {
                if (it.getString(nameIndex) == keyFile) {
                    val id = it.getString(idIndex)

                    keyUri =
                        DocumentsContract.buildDocumentUriUsingTree(
                            treeUri,
                            id
                        )
                    break
                }
            }
        }

        val savedHash = prefs.getString("key_hash", null)
        val existingKeyUri = keyUri

        if (existingKeyUri == null) {

            if (savedHash != null) {
                status.text = "Key missing! Vault remains locked."
                return
            }

            val hasWritePermission =
                resolver.persistedUriPermissions.any {
                    it.uri == treeUri && it.isWritePermission
                }

            if (!hasWritePermission) {
                throw Exception("USB write permission required.")
            }

            val key = ByteArray(32)
            SecureRandom().nextBytes(key)

            val newUri = DocumentsContract.createDocument(
                resolver,
                parentDocumentUri,
                "application/octet-stream",
                keyFile
            ) ?: throw Exception("Cannot create USB key file.")

            val encodedKey = Base64.encode(
                key,
                Base64.NO_WRAP
            )

            resolver.openOutputStream(newUri, "w")?.use {
                it.write(encodedKey)
                it.flush()
            } ?: throw Exception("Cannot write USB key.")

            val hash = MessageDigest.getInstance("SHA-256")
                .digest(key)

            val saved = prefs.edit()
                .putString(
                    "key_hash",
                    Base64.encodeToString(hash, Base64.NO_WRAP)
                )
                .commit()

            if (!saved) {
                throw Exception("Cannot save key registration.")
            }

            status.text = "USB passkey created successfully!"
            return
        }

        if (savedHash == null) {
            status.text =
                "Existing key found, but it is not registered on this phone."
            return
        }

        val encoded = resolver.openInputStream(
            existingKeyUri
        )?.use {
            it.bufferedReader().readText()
        } ?: throw Exception("Cannot read USB key.")

        val key = try {
            Base64.decode(encoded.trim(), Base64.DEFAULT)
        } catch (e: IllegalArgumentException) {
            throw Exception("USB key file is corrupted.")
        }

        if (key.size != 32) {
            throw Exception("Invalid USB key length.")
        }

        val hash = MessageDigest.getInstance("SHA-256")
            .digest(key)

        val savedHashBytes = try {
            Base64.decode(savedHash, Base64.DEFAULT)
        } catch (e: IllegalArgumentException) {
            throw Exception("Phone key registration is corrupted.")
        }

        if (MessageDigest.isEqual(hash, savedHashBytes)) {
            status.text = "USB passkey verified successfully!"
        } else {
            status.text = "Incorrect USB key! Vault locked."
        }
    }
}
