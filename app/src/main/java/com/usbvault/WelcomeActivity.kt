package com.usbvault

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.graphics.Color
import android.view.Gravity
import android.view.animation.AlphaAnimation
import android.widget.*

class WelcomeActivity : Activity() {

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.statusBarColor = Color.rgb(16, 13, 28)
        window.navigationBarColor = Color.rgb(16, 13, 28)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(16, 13, 28))
        }

        val scroll = ScrollView(this)

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(20), dp(20), dp(20), dp(24))
        }

        val artwork = ImageView(this).apply {
            setImageResource(R.drawable.vault_welcome)
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
            contentDescription = "USB Vault fantasy guardians"
        }

        content.addView(
            artwork,
            LinearLayout.LayoutParams(
                -1, dp(280)
            )
        )

        val title = TextView(this).apply {
            text = "USB VAULT"
            textSize = 30f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(211, 180, 255))
        }

        content.addView(title)

        val greeting = TextView(this).apply {
            text = "Welcome, Boss"
            textSize = 25f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(0, dp(16), 0, dp(5))
        }

        content.addView(greeting)

        val name = TextView(this).apply {
            text = "Harkirat Singh Chahal"
            textSize = 20f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(225, 202, 255))
        }

        content.addView(name)

        val subtitle = TextView(this).apply {
            text = "Your Privacy. Your Power. Your Vault."
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(Color.LTGRAY)
            setPadding(0, dp(12), 0, dp(20))
        }

        content.addView(subtitle)

        val startButton = Button(this).apply {
            text = "ENTER MY VAULT"
            textSize = 17f
            setOnClickListener {
                startActivity(
                    Intent(
                        this@WelcomeActivity,
                        MainActivity::class.java
                    )
                )
                finish()
            }
        }

        content.addView(
            startButton,
            LinearLayout.LayoutParams(-1, dp(58))
        )

        val settingsButton = Button(this).apply {
            text = "SETTINGS"
            setOnClickListener {
                Toast.makeText(
                    this@WelcomeActivity,
                    "Customisation settings coming soon!",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

        content.addView(
            settingsButton,
            LinearLayout.LayoutParams(-1, dp(52))
        )

        scroll.addView(content)
        root.addView(
            scroll,
            LinearLayout.LayoutParams(-1, -1)
        )

        setContentView(root)

        val animation = AlphaAnimation(0f, 1f).apply {
            duration = 1000
            fillAfter = true
        }

        root.startAnimation(animation)
    }
}
