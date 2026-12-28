package com.example.pocketjarvis

import android.Manifest
import android.content.*
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.text.method.ScrollingMovementMethod
import android.view.Gravity
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private var speakErrorsMode = false // false = текстом, true = в наушники
    private lateinit var tvErrorLog: TextView
    private lateinit var btnToggleMode: Button

    private val errorReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val error = intent?.getStringExtra("ERROR_TEXT") ?: return
            tvErrorLog.text = error
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 60, 40, 40)
            setBackgroundColor(Color.parseColor("#121212"))
        }

        val title = TextView(this).apply {
            text = "PocketJarvis"
            textSize = 24f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 30)
        }
        root.addView(title)

        val btnStart = Button(this).apply {
            text = "▶ Запустить ассистента"
            setOnClickListener {
                checkPermissionsAndStart()
            }
        }
        root.addView(btnStart)

        val btnStop = Button(this).apply {
            text = "⏹ Остановить ассистента"
            setOnClickListener {
                stopService(Intent(this@MainActivity, JarvisVoiceService::class.java))
                tvErrorLog.text = "Сервис остановлен."
            }
        }
        root.addView(btnStop)

        btnToggleMode = Button(this).apply {
            text = "Ошибки: Текстом на экран"
            setOnClickListener {
                speakErrorsMode = !speakErrorsMode
                text = if (speakErrorsMode) {
                    "Ошибки: В наушники (голосом)"
                } else {
                    "Ошибки: Текстом на экран"
                }
                val intent = Intent(this@MainActivity, JarvisVoiceService::class.java).apply {
                    putExtra("SPEAK_ERRORS", speakErrorsMode)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(intent)
                } else {
                    startService(intent)
                }
            }
        }
        root.addView(btnToggleMode)

        val btnCopy = Button(this).apply {
            text = "📋 Скопировать текст ошибки"
            setOnClickListener {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clip = ClipData.newPlainText("JarvisError", tvErrorLog.text)
                clipboard.setPrimaryClip(clip)
                Toast.makeText(this@MainActivity, "Текст скопирован", Toast.LENGTH_SHORT).show()
            }
        }
        root.addView(btnCopy)

        val logLabel = TextView(this).apply {
            text = "Статус и текст ошибок:"
            textSize = 14f
            setTextColor(Color.LTGRAY)
            setPadding(0, 30, 0, 10)
        }
        root.addView(logLabel)

        tvErrorLog = TextView(this).apply {
            text = "Ожидание запуска..."
            textSize = 14f
            setTextColor(Color.parseColor("#80CBC4"))
            setBackgroundColor(Color.parseColor("#1E1E1E"))
            setPadding(24, 24, 24, 24)
            movementMethod = ScrollingMovementMethod()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        root.addView(tvErrorLog)

        setContentView(root)
    }

    private fun checkPermissionsAndStart() {
        val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            perms.add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }

        val missing = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, missing.toTypedArray(), 101)
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
            tvErrorLog.text = "Откроются настройки: включите «Доступ ко всем файлам» для PocketJarvis и нажмите Запуск снова."
            val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
            return
        }

        tvErrorLog.text = "Запуск сервиса... Подождите 5–15 секунд."
        val serviceIntent = Intent(this, JarvisVoiceService::class.java).apply {
            putExtra("SPEAK_ERRORS", speakErrorsMode)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent)
        } else {
            startService(serviceIntent)
        }
    }

    override fun onResume() {
        super.onResume()
        val filter = IntentFilter("JARVIS_ERROR_EVENT")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(errorReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(errorReceiver, filter)
        }
    }

    override fun onPause() {
        super.onPause()
        unregisterReceiver(errorReceiver)
    }
}
