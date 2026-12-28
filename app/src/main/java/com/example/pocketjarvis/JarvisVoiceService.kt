package com.example.pocketjarvis

import android.app.*
import android.content.Intent
import android.media.AudioManager
import android.media.ToneGenerator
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
    private val toneGen = ToneGenerator(AudioManager.STREAM_VOICE_CALL, 80)

    private val llmModelPath = "/storage/emulated/0/Download/gemma2-2b-it-cpu-int8.task"
    private val voskModelPath = "/storage/emulated/0/Download/vosk-model-small-ru-0.22"

    override fun onCreate() {
        super.onCreate()
        startForegroundNotification()
        routeAudioToBluetooth()
        tts = TextToSpeech(this, this)
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts.language = Locale("ru", "RU")
            tts.setSpeechRate(1.15f)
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
            loadModelsAndStart()
        }
    }

    private fun loadModelsAndStart() {
        thread {
            try {
                speak("Загружаю нейросеть, подождите несколько секунд.")
                if (!File(llmModelPath).exists()) {
                    speak("Файл модели не найден в папке загрузок.")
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
                speak("Системы запущены. Я слушаю.")
            } catch (e: Exception) {
                speak("Ошибка запуска: ${e.message}")
            }
        }
    }

    override fun onResult(hypothesis: String?) {
        if (hypothesis.isNullOrEmpty() || isSpeaking || isThinking) return
        val rawText = JSONObject(hypothesis).optString("text", "").trim().lowercase()

        val triggers = listOf("джарвис", "слушай", "ассистент")
        val matchedTrigger = triggers.firstOrNull { rawText.startsWith(it) } ?: return

        val command = rawText.removePrefix(matchedTrigger).trim()
        if (command.length <= 2) return

        // 1. Проверяем, не команда ли это на запуск приложения
        val openPrefixes = listOf("открой ", "запусти ", "включи ")
        val matchedOpen = openPrefixes.firstOrNull { command.startsWith(it) }
        if (matchedOpen != null) {
            val appName = command.removePrefix(matchedOpen).trim()
            if (tryOpenApp(appName)) return
        }

        // 2. Иначе отправляем вопрос в нейросеть Gemma
        isThinking = true
        speechService?.setPause(true)
        toneGen.startTone(ToneGenerator.TONE_PROP_BEEP, 150)
        generateReply(command)
    }

    // Поиск и мгновенный запуск любого установленного приложения по имени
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
                    speak("Открываю ${info.loadLabel(pm)}")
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

                val fullPrompt = "${personalContext}Отвечай на русском языке максимально кратко, в 1-2 предложения, без списков и символов. Вопрос: $prompt"
                val reply = llmInference?.generateResponse(fullPrompt)?.trim() ?: ""
                if (reply.isNotEmpty()) {
                    speak(reply)
                } else {
                    isThinking = false
                    speechService?.setPause(false)
                }
            } catch (e: Exception) {
                isThinking = false
                speak("Сбой генерации.")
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
        val channel = NotificationChannel(channelId, "PocketJarvis", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)

        val notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("PocketJarvis активен")
            .setContentText("Жду команду «Джарвис» или «Слушай»")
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
