
package com.usbvault

import android.app.Activity
import android.os.Bundle
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.widget.*
import java.security.MessageDigest
import java.security.SecureRandom
import android.util.Base64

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
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            startActivityForResult(intent, requestCode)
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

        if (requestCode == this.requestCode &&
            resultCode == RESULT_OK
        ) {
            val uri = data?.data ?: return
            status.text = "ORIGINAL URI: ${uri}"

            status.text = "USB device selected. Checking storage..."

            contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )

            try {
                verifyOrCreateKey(uri)
            } catch (e: Exception) {
    status.text = "ORIGINAL: ${uri}\nERROR: ${e.message}"
            }
                status.text = "USB error: ${e.message}"
            }
        }
    }

    private fun verifyOrCreateKey(treeUri: Uri) {

        val resolver = contentResolver

        val childrenUri =
            DocumentsContract.buildChildDocumentsUriUsingTree(
                treeUri,
                DocumentsContract.getTreeDocumentId(treeUri)
            )

        var keyUri: Uri? = null

        resolver.query(
            childrenUri,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME
            ),
            null, null, null
        )?.use { cursor ->

            while (cursor.moveToNext()) {
                val name = cursor.getString(1)

                if (name == keyFile) {
                    val id = cursor.getString(0)
                    keyUri =
                        DocumentsContract.buildDocumentUriUsingTree(
                            treeUri, id
                        )
                    break
                }
            }
        }

        val prefs = getSharedPreferences("vault", MODE_PRIVATE)
        val savedHash = prefs.getString("key_hash", null)

        if (keyUri == null) {

            if (savedHash != null) {
                status.text = "Key missing! Vault remains locked."
                return
            }

            val key = ByteArray(32)
            SecureRandom().nextBytes(key)

            val newUri = DocumentsContract.createDocument(
                resolver,
                treeUri,
                "application/octet-stream",
                keyFile
            ) ?: throw Exception("Cannot create key file")

            resolver.openOutputStream(newUri, "w")?.use {
                it.write(Base64.encode(key, Base64.NO_WRAP))
            } ?: throw Exception("Cannot write key")

            val hash = MessageDigest.getInstance("SHA-256")
                .digest(key)

            prefs.edit()
                .putString(
                    "key_hash",
                    Base64.encodeToString(hash, Base64.NO_WRAP)
                )
                .apply()

            status.text = "USB passkey created successfully!"
            return
        }

        val encoded = resolver.openInputStream(keyUri!!)?.use {
            it.bufferedReader().readText()
        } ?: throw Exception("Cannot read key file")

        val key = Base64.decode(encoded, Base64.DEFAULT)

        val hash = MessageDigest.getInstance("SHA-256")
            .digest(key)

        val currentHash =
            Base64.encodeToString(hash, Base64.NO_WRAP)

        if (savedHash == null) {
            status.text = "Unregistered key. Cannot unlock."
        } else if (currentHash == savedHash) {
            status.text = "USB passkey verified!"
        } else {
            status.text = "Incorrect USB key! Vault locked."
        }
    }
}
