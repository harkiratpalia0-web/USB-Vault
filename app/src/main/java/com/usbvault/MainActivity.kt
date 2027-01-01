package com.usbvault

import android.app.Activity
import android.os.Bundle
import android.widget.TextView

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val text = TextView(this)
        text.text = "USB Vault\n\nYour private media vault"
        text.textSize = 24f
        text.setPadding(32, 80, 32, 32)

        setContentView(text)
    }
}
