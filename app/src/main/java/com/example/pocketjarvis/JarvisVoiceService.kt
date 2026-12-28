package com.example.pocketjarvis

import android.app.*
import android.content.Intent
import android.media.AudioManager
import android.os.Bundle
import android.os.IBinder
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.app.NotificationCompat
import de.kherud.llama.InferenceParameters
import de.kherud.llama.LlamaModel
import de.kherud.llama.ModelParameters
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
    private var llamaModel: LlamaModel? = null
    private var isSpeaking = false

    private val llmModelPath = "/storage/emulated/0/Download/model.gguf"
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
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    isSpeaking = true
                    speechService?.setPause(true)
                }

                override fun onDone(utteranceId: String?) {
                    isSpeaking = false
                    speechService?.setPause(false)
                }

                override fun onError(utteranceId: String?) {
                    isSpeaking = false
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
                    speak("Файл model.gguf не найден в папке загрузок.")
                    return@thread
                }
                val modelParams = ModelParameters()
                    .setModelFilePath(llmModelPath)
                    .setNCpuThreads(6)
                    .setCtxSize(1024)
                llamaModel = LlamaModel(modelParams)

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
        if (hypothesis.isNullOrEmpty() || isSpeaking) return
        val userText = JSONObject(hypothesis).optString("text", "").trim()

        if (userText.length > 2) {
            speechService?.setPause(true)
            generateReply(userText)
        }
    }

    private fun generateReply(prompt: String) {
        thread {
            try {
                val fullPrompt = "<|im_start|>system\nТы голосовой ассистент. Отвечай на русском языке кратко, в 1-2 предложения, без списков и смайлов.<|im_end|>\n<|im_start|>user\n$prompt<|im_end|>\n<|im_start|>assistant\n"
                val infParams = InferenceParameters(fullPrompt)
                    .setTemperature(0.6f)
                    .setNPredict(120)
                    .setStopStrings("<|im_end|>")

                val reply = StringBuilder()
                for (output in llamaModel!!.generate(infParams)) {
                    reply.append(output)
                }
                val cleanReply = reply.toString().trim()
                if (cleanReply.isNotEmpty()) {
                    speak(cleanReply)
                } else {
                    speechService?.setPause(false)
                }
            } catch (e: Exception) {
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
            .setContentText("Голосовой цикл работает в фоне")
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
        llamaModel?.close()
        tts.shutdown()
        super.onDestroy()
    }
}
