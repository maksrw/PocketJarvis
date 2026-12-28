package com.example.pocketjarvis

import android.accessibilityservice.AccessibilityService
import android.app.*
import android.content.Intent
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.app.NotificationCompat
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import java.io.File
import java.util.*
import kotlin.concurrent.thread

class JarvisVoiceService : Service(), RecognitionListener, TextToSpeech.OnInitListener {

    private var speechService: SpeechService? = null
    private lateinit var tts: TextToSpeech
    private var llmInference: LlmInference? = null
    private var isSpeaking = false
    private var isThinking = false
    private var isStarted = false
    private var speakErrors = false
    private var userTitle = "сэр"
    private val toneGen = ToneGenerator(AudioManager.STREAM_VOICE_CALL, 80)

    private val llmModelPath = "/storage/emulated/0/Download/gemma2-2b-it-cpu-int8.task"
    private val voskModelPath = "/storage/emulated/0/Download/vosk-model-small-ru-0.22"
    private val lawsFolderPath = "/storage/emulated/0/Download/laws"

    override fun onCreate() {
        super.onCreate()
        startForegroundNotification()
        routeAudioToBluetooth()
        tts = TextToSpeech(this, this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent != null) {
            if (intent.hasExtra("SPEAK_ERRORS")) {
                speakErrors = intent.getBooleanExtra("SPEAK_ERRORS", false)
            }
            if (intent.hasExtra("USER_TITLE")) {
                userTitle = intent.getStringExtra("USER_TITLE") ?: "сэр"
            }
            val textCmd = intent.getStringExtra("TEXT_COMMAND")
            if (!textCmd.isNullOrEmpty()) {
                processUserCommand(textCmd)
            }
        }
        return START_STICKY
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts.language = Locale("ru", "RU")
            tts.setPitch(0.85f)
            tts.setSpeechRate(1.08f)
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    isSpeaking = true
                    speechService?.setPause(true)
                }

                override fun onDone(utteranceId: String?) {
                    isSpeaking = false
                    isThinking = false
                    speechService?.setPause(false)
                }

                override fun onError(utteranceId: String?) {
                    isSpeaking = false
                    isThinking = false
                    speechService?.setPause(false)
                }
            })
            if (!isStarted) {
                isStarted = true
                loadModelsAndStart()
            }
        }
    }

    private fun loadModelsAndStart() {
        thread {
            try {
                val lawsDir = File(lawsFolderPath)
                if (!lawsDir.exists()) {
                    lawsDir.mkdirs()
                }

                speak("Загружаю нейросеть, подождите несколько секунд, $userTitle.")
                if (!File(llmModelPath).exists()) {
                    handleError(Exception("Файл модели не найден: $llmModelPath"))
                    return@thread
                }
                if (!File(voskModelPath).exists()) {
                    handleError(Exception("Папка Vosk не найдена: $voskModelPath"))
                    return@thread
                }

                val options = LlmInference.LlmInferenceOptions.builder()
                    .setModelPath(llmModelPath)
                    .setMaxTokens(220)
                    .build()
                llmInference = LlmInference.createFromOptions(this, options)

                val voskModel = Model(voskModelPath)
                val recognizer = Recognizer(voskModel, 16000.0f)
                speechService = SpeechService(recognizer, 16000.0f)
                speechService?.startListening(this)

                val lawsCount = lawsDir.listFiles { f -> f.extension.equals("txt", true) }?.size ?: 0
                val readyMsg = "Системы запущены. База законов: $lawsCount файлов. К вашим услугам, $userTitle."
                sendStatusToUi(readyMsg)
                speak(readyMsg)
            } catch (e: Exception) {
                handleError(e)
            }
        }
    }
    private fun handleScreenControl(command: String): Boolean {
        val acc = JarvisAccessibilityService.instance

        // Команды автокликера
        if (command.contains("включи кликер") || command.contains("запусти кликер") || command.contains("начни кликать")) {
            if (acc == null) {
                val msg = "Включите PocketJarvis в разделе Специальные возможности телефона, $userTitle."
                sendStatusToUi(msg)
                speak(msg)
                return true
            }
            acc.startAutoClicker()
            val msg = "Автокликер активирован, $userTitle."
            sendStatusToUi(msg)
            speak(msg)
            return true
        }

        if (command.contains("стоп кликер") || command.contains("останови кликер") || command.contains("выключи кликер") || command.contains("хватит кликать")) {
            acc?.stopAutoClicker()
            val msg = "Автокликер остановлен, $userTitle."
            sendStatusToUi(msg)
            speak(msg)
            return true
        }

        // Свайпы по экрану
        val swipePrefixes = listOf("листай ", "свайп ", "прокрути ")
        val matchedSwipe = swipePrefixes.firstOrNull { command.startsWith(it) }
        if (matchedSwipe != null) {
            if (acc == null) {
                val msg = "Включите PocketJarvis в Специальных возможностях, $userTitle."
                sendStatusToUi(msg)
                speak(msg)
                return true
            }
            val dir = command.removePrefix(matchedSwipe).trim()
            if (dir in listOf("вниз", "вверх", "влево", "вправо")) {
                acc.performSwipe(dir)
                return true
            }
        }

        // Системные кнопки Назад / Домой
        if (command == "назад" || command == "вернись") {
            acc?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            return true
        }
        if (command == "домой" || command == "на главный экран") {
            acc?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            return true
        }

        // Нажатие на любую кнопку по тексту
        val tapPrefixes = listOf("нажми ", "кликни ", "выбери ")
        val matchedTap = tapPrefixes.firstOrNull { command.startsWith(it) }
        if (matchedTap != null) {
            if (acc == null) {
                val msg = "Включите PocketJarvis в Специальных возможностях, $userTitle."
                sendStatusToUi(msg)
                speak(msg)
                return true
            }
            val target = command.removePrefix(matchedTap).trim()
            val clicked = acc.clickNodeByText(target)
            val msg = if (clicked) "Нажал «$target», $userTitle." else "Кнопка «$target» не найдена на экране, $userTitle."
            sendStatusToUi(msg)
            speak(msg)
            return true
        }

        return false
    }

    private fun searchLegalKnowledge(query: String): String {
        val lawsDir = File(lawsFolderPath)
        if (!lawsDir.exists() || !lawsDir.isDirectory) return ""

        val stopWords = setOf("что", "как", "где", "когда", "какой", "какая", "какие", "по", "за", "на", "в", "и", "или", "для", "про", "ли", "мне", "скажи", "расскажи", "статья", "статье", "ст")
        val keywords = query.lowercase()
            .replace(Regex("[^а-яёa-z0-9\\s]"), " ")
            .split(Regex("\\s+"))
            .filter { it.length >= 2 && it !in stopWords }

        if (keywords.isEmpty()) return ""

        val scoredBlocks = mutableListOf<Pair<Int, String>>()
        val txtFiles = lawsDir.listFiles { f -> f.isFile && f.extension.equals("txt", true) } ?: return ""

        for (file in txtFiles) {
            try {
                val buffer = StringBuilder()
                file.bufferedReader(Charsets.UTF_8).useLines { lines ->
                    for (line in lines) {
                        val trimmed = line.trim()
                        if (trimmed.isEmpty()) {
                            if (buffer.isNotEmpty()) {
                                evaluateBlock(buffer.toString(), file.nameWithoutExtension, keywords, scoredBlocks)
                                buffer.clear()
                            }
                        } else {
                            if (buffer.isNotEmpty()) buffer.append(" ")
                            buffer.append(trimmed)
                            if (buffer.length > 700) {
                                evaluateBlock(buffer.toString(), file.nameWithoutExtension, keywords, scoredBlocks)
                                buffer.clear()
                            }
                        }
                    }
                    if (buffer.isNotEmpty()) {
                        evaluateBlock(buffer.toString(), file.nameWithoutExtension, keywords, scoredBlocks)
                    }
                }
            } catch (_: Exception) {}
        }

        if (scoredBlocks.isEmpty()) return ""

        val topMatches = scoredBlocks.sortedByDescending { it.first }
            .take(3)
            .joinToString("\n---\n") { it.second }

        return "Выдержки из юридической базы пользователя:\n${topMatches.take(1600)}\n\n"
    }

    private fun evaluateBlock(block: String, sourceName: String, keywords: List<String>, results: MutableList<Pair<Int, String>>) {
        val lower = block.lowercase()
        var score = 0
        for (kw in keywords) {
            if (lower.contains(kw)) {
                score += if (kw.any { it.isDigit() }) 5 else 2
            }
        }
        if (score > 0) {
            results.add(Pair(score, "[$sourceName] $block"))
        }
    }

    private fun handleError(e: Exception) {
        val errorText = "${e.javaClass.simpleName}: ${e.message}\n\n${e.stackTraceToString().take(800)}"

        try {
            File("/storage/emulated/0/Download/jarvis_error.txt").writeText(e.stackTraceToString())
        } catch (_: Exception) {}

        sendStatusToUi(errorText)

        if (speakErrors) {
            speak("Ошибка запуска, $userTitle: ${e.message}")
        } else {
            val notification = NotificationCompat.Builder(this, "jarvis_voice")
                .setContentTitle("Ошибка PocketJarvis")
                .setContentText(e.message ?: "Неизвестная ошибка")
                .setStyle(NotificationCompat.BigTextStyle().bigText(errorText))
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .build()
            getSystemService(NotificationManager::class.java).notify(1, notification)
        }
    }

    private fun sendStatusToUi(text: String) {
        val broadcastIntent = Intent("JARVIS_ERROR_EVENT").apply {
            putExtra("ERROR_TEXT", text)
            setPackage(packageName)
        }
        sendBroadcast(broadcastIntent)
    }

    override fun onResult(hypothesis: String?) {
        if (hypothesis.isNullOrEmpty() || isSpeaking || isThinking) return
        val rawText = JSONObject(hypothesis).optString("text", "").trim().lowercase()

        val triggers = listOf("джарвис", "слушай", "ассистент")
        val matchedTrigger = triggers.firstOrNull { rawText.startsWith(it) } ?: return

        val command = rawText.removePrefix(matchedTrigger).trim()
        if (command.length <= 2) return

        processUserCommand(command)
    }

    private fun processUserCommand(rawCommand: String) {
        val command = rawCommand.trim().lowercase()

        // 1. Сначала проверяем команды управления экраном и играми
        if (handleScreenControl(command)) return

        // 2. Затем проверяем открытие приложений
        val openPrefixes = listOf("открой ", "запусти ", "включи ")
        val matchedOpen = openPrefixes.firstOrNull { command.startsWith(it) }
        if (matchedOpen != null) {
            val appName = command.removePrefix(matchedOpen).trim()
            if (tryOpenApp(appName)) return
        }

        // 3. Иначе отправляем запрос нейросети Gemma 2
        if (llmInference == null) {
            sendStatusToUi("Нейросеть ещё загружается, $userTitle. Подождите немного.")
            return
        }

        isThinking = true
        speechService?.setPause(true)
        toneGen.startTone(ToneGenerator.TONE_PROP_BEEP, 150)
        generateReply(rawCommand)
    }

    private fun tryOpenApp(spokenName: String): Boolean {
        val pm = packageManager
        val aliases = mapOf(
            "телеграм" to "telegram",
            "телеграмм" to "telegram",
            "ватсап" to "whatsapp",
            "вотсап" to "whatsapp",
            "ютуб" to "youtube",
            "ютюб" to "youtube",
            "браузер" to "chrome",
            "хром" to "chrome",
            "настройки" to "settings",
            "калькулятор" to "calculator",
            "камеру" to "camera",
            "камера" to "camera",
            "галерею" to "gallery",
            "галерея" to "gallery",
            "карты" to "maps"
        )
        val searchName = aliases[spokenName] ?: spokenName

        val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val apps = pm.queryIntentActivities(mainIntent, 0)
        for (info in apps) {
            val label = info.loadLabel(pm).toString().lowercase()
            val pkg = info.activityInfo.packageName.lowercase()
            if (label.contains(searchName) || pkg.contains(searchName)) {
                val launchIntent = pm.getLaunchIntentForPackage(info.activityInfo.packageName)
                if (launchIntent != null) {
                    launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivity(launchIntent)
                    val msg = "Открываю ${info.loadLabel(pm)}, $userTitle."
                    sendStatusToUi(msg)
                    speak(msg)
                    return true
                }
            }
        }
        return false
    }

