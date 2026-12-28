package com.example.pocketjarvis

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.AlertDialog
import android.content.*
import android.content.pm.PackageManager
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.text.method.ScrollingMovementMethod
import android.view.Gravity
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.io.File

class MainActivity : AppCompatActivity() {

    private var isRunning = false
    private var speakErrorsMode = false
    private var userTitle = "сэр" // "сэр" или "мэм"
    private var currentTheme = 0 // 0 = Mark I (Cyan), 1 = Mark II (Silver/Blue), 2 = Mark III (Red/Gold)

    private lateinit var rootLayout: LinearLayout
    private lateinit var tvHeader: TextView
    private lateinit var tvStatusBadge: TextView
    private lateinit var reactorView: ArcReactorView
    private lateinit var tvConsole: TextView
    private lateinit var etCommand: EditText
    private lateinit var btnSend: Button
    private lateinit var btnMenu: Button

    private var reactorAnimator: ObjectAnimator? = null

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val text = intent?.getStringExtra("ERROR_TEXT") ?: return
            tvConsole.text = text
            if (text.contains("Системы запущены") || text.contains("слушаю")) {
                tvStatusBadge.text = "● СИСТЕМА ОНЛАЙН"
                reactorView.setActive(true)
            } else if (text.contains("Exception") || text.contains("Ошибка") || text.contains("не найден")) {
                tvStatusBadge.text = "▲ СБОЙ СИСТЕМЫ"
                reactorView.setActive(false)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences("jarvis_prefs", Context.MODE_PRIVATE)
        speakErrorsMode = prefs.getBoolean("speak_errors", false)
        userTitle = prefs.getString("user_title", "сэр") ?: "сэр"
        currentTheme = prefs.getInt("theme_id", 0)

        buildHudInterface()
        applyTheme(currentTheme)
    }

    private fun buildHudInterface() {
        rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 48, 36, 32)
        }

        // Верхняя панель: заголовок и кнопка Меню
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val titleBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        tvHeader = TextView(this).apply {
            text = "J.A.R.V.I.S. // HUD"
            textSize = 20f
            typeface = Typeface.MONOSPACE
            setTypeface(typeface, Typeface.BOLD)
        }

        tvStatusBadge = TextView(this).apply {
            text = "○ ОЖИДАНИЕ ЗАПУСКА"
            textSize = 12f
            typeface = Typeface.MONOSPACE
        }

        titleBox.addView(tvHeader)
        titleBox.addView(tvStatusBadge)

        btnMenu = Button(this).apply {
            text = "☰ МЕНЮ"
            textSize = 13f
            typeface = Typeface.MONOSPACE
            setOnClickListener { showJarvisMenu() }
        }

        topBar.addView(titleBox)
        topBar.addView(btnMenu)
        rootLayout.addView(topBar)

        // Центральный блок: Дуговой реактор
        val reactorContainer = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                520
            ).apply {
                topMargin = 20
                bottomMargin = 20
            }
        }

                reactorView = ArcReactorView(this).apply {
            isClickable = true
            isFocusable = true
            layoutParams = FrameLayout.LayoutParams(460, 460, Gravity.CENTER)
            setOnClickListener {
                if (!isRunning) {
                    checkPermissionsAndStart()
                } else {
                    stopJarvisService()
                }
            }
                }
                

        reactorContainer.addView(reactorView)
        rootLayout.addView(reactorContainer)

        // Консоль статуса и ошибок
        tvConsole = TextView(this).apply {
            text = "Нажмите на Дуговой Реактор в центре для запуска систем, $userTitle."
            textSize = 13f
            typeface = Typeface.MONOSPACE
            setPadding(28, 24, 28, 24)
            movementMethod = ScrollingMovementMethod()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            ).apply {
                bottomMargin = 20
            }
        }
        rootLayout.addView(tvConsole)

        // Нижняя панель ручного ввода команды (как кнопка клавиатуры в jarvis-2-0-1)
        val inputBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        etCommand = EditText(this).apply {
            hint = "Ввести команду текстом..."
            textSize = 14f
            setPadding(24, 20, 24, 20)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = 16
            }
        }

        btnSend = Button(this).apply {
            text = "➤"
            textSize = 16f
            setOnClickListener {
                val cmd = etCommand.text.toString().trim()
                if (cmd.isNotEmpty()) {
                    etCommand.setText("")
                    sendTextCommandToService(cmd)
                }
            }
        }

        inputBar.addView(etCommand)
        inputBar.addView(btnSend)
        rootLayout.addView(inputBar)

        setContentView(rootLayout)
    }

    private fun showJarvisMenu() {
        val errorModeLabel = if (speakErrorsMode) "Ошибки: В наушники (голосом)" else "Ошибки: Текстом на экран"
        val themeNames = arrayOf("Mark I (Неоновый синий)", "Mark II (Стальной лед)", "Mark III (Красно-золотой)")
        val items = arrayOf(
            "🎨 Тема: ${themeNames[currentTheme]}",
            "👤 Обращение: ${userTitle.replaceFirstChar { it.uppercase() }}",
            "🔊 $errorModeLabel",
            "📝 Мои заметки (memory.txt)",
            "📋 Скопировать текст из консоли",
            "⏹ Остановить службы"
        )

        AlertDialog.Builder(this)
            .setTitle("Системное меню J.A.R.V.I.S.")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> {
                        currentTheme = (currentTheme + 1) % 3
                        getSharedPreferences("jarvis_prefs", Context.MODE_PRIVATE)
                            .edit().putInt("theme_id", currentTheme).apply()
                        applyTheme(currentTheme)
                    }
                    1 -> {
                        userTitle = if (userTitle == "сэр") "мэм" else "сэр"
                        getSharedPreferences("jarvis_prefs", Context.MODE_PRIVATE)
                            .edit().putString("user_title", userTitle).apply()
                        syncSettingsWithService()
                        Toast.makeText(this, "Обращение изменено: $userTitle", Toast.LENGTH_SHORT).show()
                    }
                    2 -> {
                        speakErrorsMode = !speakErrorsMode
                        getSharedPreferences("jarvis_prefs", Context.MODE_PRIVATE)
                            .edit().putBoolean("speak_errors", speakErrorsMode).apply()
                        syncSettingsWithService()
                        val modeText = if (speakErrorsMode) "в наушники" else "текстом на экран"
                        Toast.makeText(this, "Вывод ошибок: $modeText", Toast.LENGTH_SHORT).show()
                    }
                    3 -> showNotesDialog()
                    4 -> {
                        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("JarvisLog", tvConsole.text))
                        Toast.makeText(this, "Скопировано в буфер обмена", Toast.LENGTH_SHORT).show()
                    }
                    5 -> stopJarvisService()
                }
            }
            .show()
    }

    private fun showNotesDialog() {
        val memoryFile = File("/storage/emulated/0/Download/memory.txt")
        val currentText = try {
            if (memoryFile.exists()) memoryFile.readText(Charsets.UTF_8) else ""
        } catch (e: Exception) {
            "Ошибка чтения memory.txt: ${e.message}"
        }

        val editBox = EditText(this).apply {
            setText(currentText)
            minLines = 6
            gravity = Gravity.TOP
            setPadding(30, 30, 30, 30)
        }

        AlertDialog.Builder(this)
            .setTitle("База памяти (memory.txt)")
            .setView(editBox)
            .setPositiveButton("Сохранить") { _, _ ->
                try {
                    memoryFile.writeText(editBox.text.toString(), Charsets.UTF_8)
                    Toast.makeText(this, "Память обновлена, $userTitle", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    tvConsole.text = "Не удалось сохранить заметки: ${e.message}"
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun applyTheme(themeId: Int) {
        val bgColor: Int
        val primaryColor: Int
        val panelColor: Int

        when (themeId) {
            1 -> {
                bgColor = Color.parseColor("#0D131A")
                primaryColor = Color.parseColor("#B0E0E6")
                panelColor = Color.parseColor("#16202A")
            }
            2 -> {
                bgColor = Color.parseColor("#180808")
                primaryColor = Color.parseColor("#FFB300")
                panelColor = Color.parseColor("#2A1010")
            }
            else -> {
                bgColor = Color.parseColor("#050B14")
                primaryColor = Color.parseColor("#00E5FF")
                panelColor = Color.parseColor("#0B192C")
            }
        }

        rootLayout.setBackgroundColor(bgColor)
        tvHeader.setTextColor(primaryColor)
        tvStatusBadge.setTextColor(primaryColor)
        tvConsole.setTextColor(primaryColor)
        etCommand.setTextColor(primaryColor)
        etCommand.setHintTextColor(Color.argb(120, Color.red(primaryColor), Color.green(primaryColor), Color.blue(primaryColor)))

        val panelBg = GradientDrawable().apply {
            setColor(panelColor)
            cornerRadius = 24f
            setStroke(2, primaryColor)
        }
        tvConsole.background = panelBg
        etCommand.background = panelBg

        val btnBg = GradientDrawable().apply {
            setColor(panelColor)
            cornerRadius = 20f
            setStroke(2, primaryColor)
        }
        btnMenu.background = btnBg
        btnMenu.setTextColor(primaryColor)
        btnSend.background = btnBg
        btnSend.setTextColor(primaryColor)

        reactorView.setThemeColor(primaryColor)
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
            tvConsole.text = "Откроются настройки: включите «Доступ ко всем файлам» для PocketJarvis и нажмите на Реактор снова."
            val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
            return
        }

        isRunning = true
        tvStatusBadge.text = "◌ ИНИЦИАЛИЗАЦИЯ..."
        tvConsole.text = "Загрузка нейросети и голосовых модулей, $userTitle..."
        reactorView.setActive(true)
        startReactorRotation()

        val serviceIntent = Intent(this, JarvisVoiceService::class.java).apply {
            putExtra("SPEAK_ERRORS", speakErrorsMode)
            putExtra("USER_TITLE", userTitle)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent)
        } else {
            startService(serviceIntent)
        }
    }

    private fun stopJarvisService() {
        isRunning = false
        stopService(Intent(this, JarvisVoiceService::class.java))
        tvStatusBadge.text = "○ СИСТЕМА ОТКЛЮЧЕНА"
        tvConsole.text = "Все службы остановлены, $userTitle."
        reactorView.setActive(false)
        reactorAnimator?.cancel()
    }

    private fun syncSettingsWithService() {
        if (!isRunning) return
        val intent = Intent(this, JarvisVoiceService::class.java).apply {
            putExtra("SPEAK_ERRORS", speakErrorsMode)
            putExtra("USER_TITLE", userTitle)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
    }

    private fun sendTextCommandToService(command: String) {
        if (!isRunning) {
            Toast.makeText(this, "Сначала запустите реактор, $userTitle", Toast.LENGTH_SHORT).show()
            return
        }
        tvConsole.text = "Вы: $command\nОбработка запроса..."
        val intent = Intent(this, JarvisVoiceService::class.java).apply {
            putExtra("TEXT_COMMAND", command)
        }
        startService(intent)
    }

    private fun startReactorRotation() {
        reactorAnimator?.cancel()
        reactorAnimator = ObjectAnimator.ofFloat(reactorView, "rotation", 0f, 360f).apply {
            duration = 12000
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            start()
        }
    }

    override fun onResume() {
        super.onResume()
        val filter = IntentFilter("JARVIS_ERROR_EVENT")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(statusReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(statusReceiver, filter)
        }
    }

    override fun onPause() {
        super.onPause()
        unregisterReceiver(statusReceiver)
    }

    class ArcReactorView(context: Context) : View(context) {
        private var mainColor = Color.parseColor("#00E5FF")
        private var active = false
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        fun setThemeColor(color: Int) {
            mainColor = color
            invalidate()
        }

        fun setActive(isActive: Boolean) {
            active = isActive
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val maxR = minOf(cx, cy) - 16f

            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 6f
            paint.color = mainColor
            paint.alpha = if (active) 255 else 110
            canvas.drawCircle(cx, cy, maxR, paint)

            paint.strokeWidth = 14f
            val rect = RectF(cx - maxR * 0.78f, cy - maxR * 0.78f, cx + maxR * 0.78f, cy + maxR * 0.78f)
            for (i in 0 until 8) {
                canvas.drawArc(rect, i * 45f + 6f, 33f, false, paint)
            }

            paint.strokeWidth = 4f
            canvas.drawCircle(cx, cy, maxR * 0.52f, paint)

            paint.style = Paint.Style.FILL
            paint.alpha = if (active) 210 else 60
            canvas.drawCircle(cx, cy, maxR * 0.34f, paint)
        }
    }
}
