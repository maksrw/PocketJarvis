package com.example.pocketjarvis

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
                    .setMaxTokens(160)
                    .build()
                llmInference = LlmInference.createFromOptions(this, options)

                val voskModel = Model(voskModelPath)
                val recognizer = Recognizer(voskModel, 16000.0f)
                speechService = SpeechService(recognizer, 16000.0f)
                speechService?.startListening(this)

                val readyMsg = "Системы запущены. К вашим услугам, $userTitle. Я слушаю."
                sendStatusToUi(readyMsg)
                speak(readyMsg)
            } catch (e: Exception) {
                handleError(e)
            }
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
        val openPrefixes = listOf("открой ", "запусти ", "включи ")
        val matchedOpen = openPrefixes.firstOrNull { command.startsWith(it) }
        if (matchedOpen != null) {
            val appName = command.removePrefix(matchedOpen).trim()
            if (tryOpenApp(appName)) return
        }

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

    private fun generateReply(prompt: String) {
        thread {
            try {
                val memoryFile = File("/storage/emulated/0/Download/memory.txt")
                val personalContext = if (memoryFile.exists()) {
                    val content = memoryFile.readText(Charsets.UTF_8).take(1500)
                    "Используй эти личные заметки пользователя для ответа:\n$content\n\n"
                } else {
                    ""
                }

                val fullPrompt = "${personalContext}Ты — голосовой ИИ-помощник Джарвис. Обращайся к пользователю «$userTitle», отвечай на русском языке вежливо и максимально кратко (1-2 предложения), без списков и символов. Вопрос: $prompt"
                val reply = llmInference?.generateResponse(fullPrompt)?.trim() ?: ""
                if (reply.isNotEmpty()) {
                    sendStatusToUi("Джарвис: $reply")
                    speak(reply)
                } else {
                    isThinking = false
                    speechService?.setPause(false)
                }
            } catch (e: Exception) {
                isThinking = false
                speechService?.setPause(false)
                handleError(e)
            }
        }
    }

    private fun speak(text: String) {
        val params = Bundle()
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, params, "JARVIS_ID")
    }

    private fun routeAudioToBluetooth() {
        val audioManager = getSystemService(AUDIO_SERVICE) as AudioManager
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        audioManager.startBluetoothSco()
        audioManager.isBluetoothScoOn = true
    }

    private fun startForegroundNotification() {
        val channelId = "jarvis_voice"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(channelId, "PocketJarvis", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }

        val notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("J.A.R.V.I.S. активен")
            .setContentText("Жду команду «Джарвис» или «Слушай», $userTitle")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .build()

        startForeground(1, notification)
    }

    override fun onPartialResult(hypothesis: String?) {}
    override fun onFinalResult(hypothesis: String?) {}
    override fun onError(exception: Exception?) {}
    override fun onTimeout() {}
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        speechService?.stop()
        speechService?.shutdown()
        llmInference?.close()
        tts.shutdown()
        toneGen.release()
        super.onDestroy()
    }
}
