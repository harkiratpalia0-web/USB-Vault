package com.example.usbvault

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class MainActivity : ComponentActivity() {
    private val chooseUsb = 100
    private val chooseMedia = 101
    private var usbTree: Uri? = null
    private var key: ByteArray? = null
    private lateinit var status: TextView
    private lateinit var items: LinearLayout
    private val handler = Handler(Looper.getMainLooper())
    private val vault by lazy { File(filesDir, "vault").apply { mkdirs() } }

    private val watcher = object : Runnable {
        override fun run() {
            val stillPresent = verifyUsbKey()
            if (!stillPresent) lockVault()
            updateUi()
            handler.postDelayed(this, 1200)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        usbTree = getPreferences(MODE_PRIVATE).getString("usb", null)?.let(Uri::parse)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 32, 28, 24)
        }
        root.addView(TextView(this).apply { text = "USB Vault"; textSize = 28f })
        status = TextView(this).apply { textSize = 16f; setPadding(0, 18, 0, 18) }
        root.addView(status)
        root.addView(Button(this).apply {
            text = "1. Connect USB and select its folder"
            setOnClickListener {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), chooseUsb)
            }
        })
        root.addView(Button(this).apply {
            text = "2. Create USB key (first time only)"
            setOnClickListener { createKeyOnUsb() }
        })
        root.addView(Button(this).apply {
            text = "3. Encrypt photos/videos"
            setOnClickListener {
                if (key == null) toast("Connect USB and unlock first.")
                else {
                    val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "*/*"
                        putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*"))
                        putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                    }
                    startActivityForResult(i, chooseMedia)
                }
            }
        })
        root.addView(TextView(this).apply {
            text = "Encrypted copies are stored privately inside this app. Originals are not deleted."
            setPadding(0, 12, 0, 12)
        })
        items = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(items)
        setContentView(ScrollView(this).apply { addView(root) })
        updateUi()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != Activity.RESULT_OK || data == null) return
        if (requestCode == chooseUsb) {
            val uri = data.data ?: return
            val flags = data.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            contentResolver.takePersistableUriPermission(uri, flags)
            usbTree = uri
            getPreferences(MODE_PRIVATE).edit().putString("usb", uri.toString()).apply()
            loadKey()
            updateUi()
        } else if (requestCode == chooseMedia) {
            val clip = data.clipData
            if (clip != null) {
                for (i in 0 until clip.itemCount) encryptUri(clip.getItemAt(i).uri)
            } else data.data?.let { encryptUri(it) }
            updateUi()
        }
    }

    private fun usbKeyFile(): DocumentFile? {
        val tree = usbTree?.let { DocumentFile.fromTreeUri(this, it) } ?: return null
        return tree.findFile("USBVAULT.key")
    }

    private fun loadKey() {
        try {
            val f = usbKeyFile() ?: run { key = null; return }
            val b = contentResolver.openInputStream(f.uri)?.use { it.readBytes() }
            key = if (b?.size == 32) b else null
        } catch (_: Exception) { key = null }
    }

    private fun verifyUsbKey(): Boolean {
        val current = key ?: return false
        return try {
            val f = usbKeyFile() ?: return false
            val b = contentResolver.openInputStream(f.uri)?.use { it.readBytes() } ?: return false
            b.size == 32 && b.contentEquals(current)
        } catch (_: Exception) { false }
    }

    private fun createKeyOnUsb() {
        try {
            val tree = usbTree?.let { DocumentFile.fromTreeUri(this, it) }
                ?: return toast("First select the USB folder.")
            if (tree.findFile("USBVAULT.key") != null)
                return toast("A key already exists. Use the existing key; do not overwrite it.")
            val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
            val f = tree.createFile("application/octet-stream", "USBVAULT.key")
                ?: return toast("Could not create the key file on this USB.")
            contentResolver.openOutputStream(f.uri)?.use { it.write(bytes) }
            key = bytes
            toast("USB key created. Keep this pendrive safe and make a secure backup.")
            updateUi()
        } catch (e: Exception) { toast("Could not create key: ${e.message}") }
    }

    private fun encryptUri(uri: Uri) {
        try {
            val k = key ?: return toast("Vault locked.")
            val name = "media_${System.currentTimeMillis()}.uv"
            val plain = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return toast("Could not read selected media.")
            val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(k, "AES"), GCMParameterSpec(128, iv))
            val encrypted = c.doFinal(plain)
            File(vault, name).outputStream().use { it.write(iv); it.write(encrypted) }
            plain.fill(0)
            toast("Encrypted copy saved. Original is unchanged.")
        } catch (e: Exception) { toast("Encryption failed: ${e.message}") }
    }

    private fun decrypt(file: File) {
        try {
            val k = key ?: return toast("Vault locked. Connect USB.")
            if (!verifyUsbKey()) { lockVault(); return toast("USB key not detected.") }
            val all = file.readBytes()
            require(all.size > 12) { "Damaged vault file" }
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, SecretKeySpec(k, "AES"), GCMParameterSpec(128, all.copyOfRange(0, 12)))
            val plain = c.doFinal(all.copyOfRange(12, all.size))
            val out = File(cacheDir, "recovered_${System.currentTimeMillis()}")
            out.writeBytes(plain)
            plain.fill(0)
            val view = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(Uri.fromFile(out), "*/*")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            toast("Decrypted copy saved temporarily in app cache. Use Share/Open to view it.")
        } catch (e: Exception) { toast("Could not decrypt: ${e.message}") }
    }

    private fun lockVault() { key?.fill(0); key = null }

    private fun updateUi() {
        status.text = if (key != null && verifyUsbKey()) "UNLOCKED — USB key detected"
        else "LOCKED — connect USB and select its folder"
        items.removeAllViews()
        val files = vault.listFiles()?.filter { it.extension == "uv" } ?: emptyList()
        if (files.isEmpty()) items.addView(TextView(this).apply { text = "No encrypted media yet." })
        files.forEach { f ->
            items.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(TextView(this@MainActivity).apply {
                    text = f.name; textSize = 14f
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(Button(this@MainActivity).apply {
                    text = "Decrypt"; isEnabled = key != null
                    setOnClickListener { decrypt(f) }
                })
            })
        }
    }

    override fun onResume() {
        super.onResume()
        handler.removeCallbacks(watcher)
        handler.post(watcher)
    }
    override fun onPause() {
        handler.removeCallbacks(watcher)
        lockVault()
        super.onPause()
    }
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}
