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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this)
        layout.orientation = LinearLayout.VERTICAL
        layout.setPadding(32, 60, 32, 32)

        val title = TextView(this)
        title.text = "USB Vault"
        title.textSize = 28f

        status = TextView(this)
        status.text = "Connect your USB pendrive."

        val button = Button(this)
        button.text = "Select USB Pendrive"

        button.setOnClickListener {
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

        layout.addView(title)
        layout.addView(status)
        layout.addView(button)

        setContentView(layout)
    }

    override fun onActivityResult(
        requestCode: Int,
        resultCode: Int,
        data: Intent?
    ) {
        super.onActivityResult(requestCode, resultCode, data)

        if (requestCode != this.requestCode) return

        if (resultCode != RESULT_OK) {
            status.text = "USB folder selection cancelled."
            return
        }

        val resultIntent = data ?: run {
            status.text = "USB error: No folder returned."
            return
        }

        val uri = resultIntent.data ?: run {
            status.text = "USB error: Invalid folder URI."
            return
        }

        try {
            val flags = resultIntent.flags and (
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )

            if (flags and Intent.FLAG_GRANT_READ_URI_PERMISSION == 0 ||
                flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION == 0
            ) {
                throw Exception("USB read/write permission not granted.")
            }

            contentResolver.takePersistableUriPermission(
                uri,
                flags
            )

            status.text = "USB selected. Checking storage..."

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

        resolver.query(
            childrenUri,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME
            ),
            null,
            null,
            null
        )?.use { cursor ->

            val idIndex = cursor.getColumnIndexOrThrow(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID
            )

            val nameIndex = cursor.getColumnIndexOrThrow(
                DocumentsContract.Document.COLUMN_DISPLAY_NAME
            )

            while (cursor.moveToNext()) {

                val name = cursor.getString(nameIndex)

                if (name == keyFile) {

                    val id = cursor.getString(idIndex)

                    keyUri =
                        DocumentsContract.buildDocumentUriUsingTree(
                            treeUri,
                            id
                        )

                    break
                }
            }
        } ?: throw Exception("Cannot read USB folder.")

        val prefs = getSharedPreferences(
            "vault",
            MODE_PRIVATE
        )

        val savedHash = prefs.getString("key_hash", null)

        val existingKeyUri = keyUri

        if (existingKeyUri == null) {

            if (savedHash != null) {
                status.text =
                    "Key missing! Vault remains locked."
                return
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

            val hashSaved = prefs.edit()
                .putString(
                    "key_hash",
                    Base64.encodeToString(
                        hash,
                        Base64.NO_WRAP
                    )
                )
                .commit()

            if (!hashSaved) {
                throw Exception("Cannot save key registration.")
            }

            status.text =
                "USB passkey created successfully!"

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
