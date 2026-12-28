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
                speak("Системы запущены. Скажите Джарвис или Слушай перед вопросом.")
            } catch (e: Exception) {
                speak("Ошибка запуска: ${e.message}")
            }
        }
    }

    override fun onResult(hypothesis: String?) {
        if (hypothesis.isNullOrEmpty() || isSpeaking || isThinking) return
        val rawText = JSONObject(hypothesis).optString("text", "").trim().lowercase()

        // Реагируем только на слово-активатор, чтобы игнорировать шум и шорохи
        val triggers = listOf("джарвис", "слушай", "ассистент")
        val matchedTrigger = triggers.firstOrNull { rawText.startsWith(it) } ?: return

        val question = rawText.removePrefix(matchedTrigger).trim()
        if (question.length > 3) {
            isThinking = true
            speechService?.setPause(true)
            toneGen.startTone(ToneGenerator.TONE_PROP_BEEP, 150) // Короткий сигнал: вопрос принят
            generateReply(question)
        }
    }

    private fun generateReply(prompt: String) {
        thread {
            try {
                val fullPrompt = "Отвечай на русском языке максимально кратко, в 1-2 предложения, без списков и символов. Вопрос: $prompt"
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
