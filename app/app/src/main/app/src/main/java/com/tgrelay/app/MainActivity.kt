package com.tgrelay.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("cfg", MODE_PRIVATE)
        val pad = (16 * resources.displayMetrics.density).toInt()

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(pad, pad, pad, pad)

        val host = EditText(this)
        host.hint = "Адрес Worker (name.account.workers.dev)"
        host.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        host.setText(prefs.getString("host", ""))

        val token = EditText(this)
        token.hint = "Токен"
        token.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        token.setText(prefs.getString("token", ""))

        val start = Button(this)
        start.text = "Включить"
        start.setOnClickListener {
            val h = host.text.toString().trim()
                .removePrefix("https://").removePrefix("wss://").trimEnd('/')
            val t = token.text.toString().trim()
            if (h.isEmpty() || t.isEmpty()) {
                Toast.makeText(this, "Заполните адрес и токен", Toast.LENGTH_SHORT).show()
            } else {
                prefs.edit().putString("host", h).putString("token", t).apply()
                if (Build.VERSION.SDK_INT >= 33) {
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
                }
                val i = Intent(this, BridgeService::class.java)
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
                Toast.makeText(this, "Мост запущен", Toast.LENGTH_SHORT).show()
            }
        }

        val stop = Button(this)
        stop.text = "Выключить"
        stop.setOnClickListener {
            stopService(Intent(this, BridgeService::class.java))
            Toast.makeText(this, "Мост остановлен", Toast.LENGTH_SHORT).show()
        }

        val add = Button(this)
        add.text = "Добавить прокси в Telegram"
        add.setOnClickListener {
            try {
                startActivity(Intent(Intent.ACTION_VIEW,
                    Uri.parse("tg://socks?server=127.0.0.1&port=1080")))
            } catch (e: Exception) {
                Toast.makeText(this, "Telegram не найден", Toast.LENGTH_SHORT).show()
            }
        }

        root.addView(host)
        root.addView(token)
        root.addView(start)
        root.addView(stop)
        root.addView(add)
        val sv = ScrollView(this)
        sv.addView(root)
        setContentView(sv)
    }
