package com.usbvault

import android.app.Activity
import android.os.Bundle
import android.content.Context
import android.hardware.usb.UsbManager
import android.os.Environment
import android.widget.*
import java.io.File

class MainActivity : Activity() {

    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this)
        layout.orientation = LinearLayout.VERTICAL
        layout.setPadding(32, 60, 32, 32)

        val title = TextView(this)
        title.text = "Private Media Vault"
        title.textSize = 26f

        status = TextView(this)
        status.text = "Connect your USB pendrive"

        val button = Button(this)
        button.text = "Check USB Key"

        button.setOnClickListener {
            checkUsbKey()
        }

        layout.addView(title)
        layout.addView(status)
        layout.addView(button)

        setContentView(layout)
    }

    private fun checkUsbKey() {
        val usbManager = getSystemService(Context.USB_SERVICE) as UsbManager

        val devices = usbManager.deviceList

        if (devices.isNotEmpty()) {
            status.text = "USB device detected. Checking storage..."
        } else {
            status.text = "No USB device detected."
        }
    }
}
