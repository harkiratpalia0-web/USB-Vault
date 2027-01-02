
package com.usbvault

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.graphics.Color
import android.view.Gravity
import android.view.animation.AlphaAnimation
import android.widget.*

class WelcomeActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.statusBarColor = Color.rgb(16, 13, 28)
        window.navigationBarColor = Color.rgb(16, 13, 28)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(20, 24, 20, 24)
            setBackgroundColor(Color.rgb(16, 13, 28))
        }

        val artwork = ImageView(this).apply {
            setImageResource(R.drawable.vault_welcome)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "USB Vault fantasy guardians"
        }

        layout.addView(
            artwork,
            LinearLayout.LayoutParams(
                -1, 0, 1f
            )
        )

        val greeting = TextView(this).apply {
            text = "Welcome, Boss\nHarkirat Singh Chahal"
            textSize = 23f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(8, 16, 8, 20)
        }

        layout.addView(greeting)

        val startButton = Button(this).apply {
            text = "ENTER MY VAULT"
            textSize = 17f
            setOnClickListener {
                startActivity(
                    Intent(this@WelcomeActivity, MainActivity::class.java)
                )
                finish()
            }
        }

        layout.addView(
            startButton,
            LinearLayout.LayoutParams(-1, 58)
        )

        val animation = AlphaAnimation(0.0f, 1.0f).apply {
            duration = 1400
            fillAfter = true
        }

        layout.startAnimation(animation)

        setContentView(layout)
    }
}
