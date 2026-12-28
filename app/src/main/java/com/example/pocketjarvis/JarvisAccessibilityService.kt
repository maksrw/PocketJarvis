package com.example.pocketjarvis

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.Locale

class JarvisAccessibilityService : AccessibilityService() {

    companion object {
        var instance: JarvisAccessibilityService? = null
    }

    private val handler = Handler(Looper.getMainLooper())
    private var isAutoClicking = false
    private var isTrackingSeries = false
    private val priceHistory = mutableListOf<Double>()

    private val clickerRunnable = object : Runnable {
        override fun run() {
            if (!isAutoClicking) return
            val metrics = resources.displayMetrics
            tapAt(metrics.widthPixels / 2f, metrics.heightPixels / 2f)
            handler.postDelayed(this, 180)
        }
    }

    private val trackerRunnable = object : Runnable {
        override fun run() {
            if (!isTrackingSeries) return
            capturePrimaryNumberFromScreen()
            handler.postDelayed(this, 3000)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {
        stopAutoClicker()
        stopSeriesTracker()
    }

    override fun onDestroy() {
        stopAutoClicker()
        stopSeriesTracker()
        instance = null
        super.onDestroy()
    }

    fun startAutoClicker() {
        if (isAutoClicking) return
        isAutoClicking = true
        handler.post(clickerRunnable)
    }

    fun stopAutoClicker() {
        isAutoClicking = false
        handler.removeCallbacks(clickerRunnable)
    }

    fun startSeriesTracker() {
        priceHistory.clear()
        isTrackingSeries = true
        capturePrimaryNumberFromScreen()
        handler.postDelayed(trackerRunnable, 3000)
    }

    fun stopSeriesTracker() {
        isTrackingSeries = false
        handler.removeCallbacks(trackerRunnable)
    }

    private fun capturePrimaryNumberFromScreen() {
        val root = rootInActiveWindow ?: return
        val numbers = mutableListOf<Double>()
        collectNumbersRecursive(root, numbers)

        val candidate = numbers.firstOrNull { it > 0.0001 && it < 10_000_000.0 } ?: return
        if (priceHistory.isEmpty() || priceHistory.last() != candidate) {
            priceHistory.add(candidate)
            if (priceHistory.size > 50) {
                priceHistory.removeAt(0)
            }
        }
    }

    private fun collectNumbersRecursive(node: AccessibilityNodeInfo?, outList: MutableList<Double>) {
        if (node == null) return
        val text = node.text?.toString()?.trim()
        if (!text.isNullOrEmpty()) {
            val cleaned = text.replace(" ", "").replace("\u00A0", "").replace(",", ".")
            val match = Regex("""\d+\.\d+|\d{2,}""").find(cleaned)
            val value = match?.value?.toDoubleOrNull()
            if (value != null) {
                outList.add(value)
            }
        }
        for (i in 0 until node.childCount) {
            collectNumbersRecursive(node.getChild(i), outList)
        }
    }

    fun getSeriesAnalysisReport(): String {
        if (priceHistory.size < 3) {
            return "Недостаточно точек для расчёта (собрано ${priceHistory.size} из минимум 3). Подождите обновления значений на экране."
        }

        val first = priceHistory.first()
        val last = priceHistory.last()
        val changePct = ((last - first) / first) * 100.0
        val sma = priceHistory.average()

        val period = minOf(14, priceHistory.size - 1)
        var gains = 0.0
        var losses = 0.0
        val startIndex = priceHistory.size - period
        for (i in startIndex until priceHistory.size) {
            val diff = priceHistory[i] - priceHistory[i - 1]
            if (diff > 0) gains += diff else losses -= diff
        }
        val rsi = if (losses == 0.0) 100.0 else 100.0 - (100.0 / (1.0 + (gains / losses)))
        val trendWord = if (last >= sma) "выше скользящей средней (восходящий импульс)" else "ниже скользящей средней (нисходящий импульс)"

        return String.format(
            Locale.US,
            "Точек в ряду: %d. Текущее значение: %.4f (старт: %.4f, изменение: %+.2f%%). Средняя SMA: %.4f — значение %s. Индекс RSI: %.1f.",
            priceHistory.size, last, first, changePct, sma, trendWord, rsi
        )
    }

    fun tapAt(x: Float, y: Float) {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 50))
            .build()
        dispatchGesture(gesture, null, null)
    }

    fun performSwipe(direction: String) {
        val metrics = resources.displayMetrics
        val w = metrics.widthPixels.toFloat()
        val h = metrics.heightPixels.toFloat()
        val path = Path()

        when (direction) {
            "вниз" -> {
                path.moveTo(w * 0.5f, h * 0.75f)
                path.lineTo(w * 0.5f, h * 0.25f)
            }
            "вверх" -> {
                path.moveTo(w * 0.5f, h * 0.25f)
                path.lineTo(w * 0.5f, h * 0.75f)
            }
            "влево" -> {
                path.moveTo(w * 0.8f, h * 0.5f)
                path.lineTo(w * 0.2f, h * 0.5f)
            }
            "вправо" -> {
                path.moveTo(w * 0.2f, h * 0.5f)
                path.lineTo(w * 0.8f, h * 0.5f)
            }
        }

        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 300))
            .build()
        dispatchGesture(gesture, null, null)
    }

    fun clickNodeByText(targetText: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val matches = root.findAccessibilityNodeInfosByText(targetText)
        for (node in matches) {
            var current: AccessibilityNodeInfo? = node
            while (current != null) {
                if (current.isClickable) {
                    return current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                }
                current = current.parent
            }
        }
        return false
    }
}
