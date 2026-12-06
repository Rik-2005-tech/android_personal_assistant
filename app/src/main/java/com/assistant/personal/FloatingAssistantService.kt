package com.assistant.personal

import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.IBinder
import android.speech.tts.TextToSpeech
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale
import kotlin.math.abs

class FloatingAssistantService : Service() {

    companion object {
        const val EXTRA_SCREEN_APP = "extra_screen_app"
        const val EXTRA_SCREEN_TEXT = "extra_screen_text"
        const val EXTRA_SCREEN_IMAGE_PATH = "extra_screen_image_path"
        const val EXTRA_OPEN_SEARCH_TAB = "extra_open_search_tab"

        @Volatile
        var isRunning: Boolean = false
            private set
    }

    private var windowManager: WindowManager? = null
    private var bubbleView: View? = null
    private var sheetView: View? = null
    private var tts: TextToSpeech? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics).toInt()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) tts?.language = Locale.US
        }

        val size = dp(52)
        val orb = FrameLayout(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.parseColor("#090D1A"), Color.parseColor("#0E3460"))
            ).apply {
                shape = GradientDrawable.OVAL
                setStroke(dp(2), Color.parseColor("#38BDF8"))
            }
            elevation = dp(8).toFloat()
            val icon = ImageView(this@FloatingAssistantService).apply {
                setImageResource(R.drawable.ic_floating_prism)
                setPadding(dp(10), dp(10), dp(10), dp(10))
            }
            addView(icon, FrameLayout.LayoutParams(size, size))
        }

        val params = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(14)
            y = dp(180)
        }

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f

        orb.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = initialX + (event.rawX - initialTouchX).toInt()
                    params.y = initialY + (event.rawY - initialTouchY).toInt()
                    windowManager?.updateViewLayout(orb, params)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val movedX = abs(event.rawX - initialTouchX)
                    val movedY = abs(event.rawY - initialTouchY)
                    if (movedX < 15 && movedY < 15) {
                        triggerScreenAssistant()
                    }
                    true
                }
                else -> false
            }
        }

        bubbleView = orb
        windowManager?.addView(orb, params)
    }

    private fun triggerScreenAssistant() {
        val svc = AssistantAccessibilityService.instance
        if (svc == null) {
            showAssistantSheet(
                appPkg = "",
                screenText = "Enable UI Access in the app's top bar so Screen Assistant can read and screenshot your screen.",
                tempImagePath = null
            )
            return
        }
        bubbleView?.visibility = View.INVISIBLE
        bubbleView?.postDelayed({
            svc.captureScreenBitmapAndText { appPkg, screenText, tempImagePath ->
                bubbleView?.visibility = View.VISIBLE
                showAssistantSheet(appPkg, screenText, tempImagePath)
            }
        }, 90L)
    }

    private fun dismissAssistantSheet(tempImagePath: String?) {
        sheetView?.let { runCatching { windowManager?.removeView(it) } }
        sheetView = null
        if (!tempImagePath.isNullOrBlank()) {
            runCatching { File(tempImagePath).delete() }
        }
    }

    private fun showAssistantSheet(appPkg: String, screenText: String, tempImagePath: String?) {
        dismissAssistantSheet(null)

        val memory = AssistantMemoryStore(this)
        val geminiKey = memory.getGeminiApiKey()
        var activeTempImage = tempImagePath

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(16))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F50F172A"))
                setStroke(dp(1), Color.parseColor("#38BDF8"))
                cornerRadius = dp(22).toFloat()
            }
            elevation = dp(16).toFloat()
        }

        // Header row
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val titleTv = TextView(this).apply {
            text = "Screen Assistant"
            setTextColor(Color.WHITE)
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
        }
        val subTv = TextView(this).apply {
            val appLabel = appPkg.substringAfterLast('.').ifBlank { "Current Screen" }
            val shotTag = if (!activeTempImage.isNullOrBlank()) " • Screenshot ready" else ""
            text = "$appLabel$shotTag"
            setTextColor(Color.parseColor("#93C5FD"))
            textSize = 11.5f
        }
        titleCol.addView(titleTv)
        titleCol.addView(subTv)

        val openAppBtn = TextView(this).apply {
            text = "Open App"
            setTextColor(Color.parseColor("#38BDF8"))
            textSize = 12f
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener {
                val launch = Intent(this@FloatingAssistantService, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    putExtra(EXTRA_SCREEN_APP, appPkg)
                    putExtra(EXTRA_SCREEN_TEXT, screenText)
                    putExtra(EXTRA_SCREEN_IMAGE_PATH, activeTempImage.orEmpty())
                    putExtra(EXTRA_OPEN_SEARCH_TAB, true)
                }
                dismissAssistantSheet(null)
                startActivity(launch)
            }
        }
        val closeBtn = TextView(this).apply {
            text = "✕"
            setTextColor(Color.parseColor("#CBD5E1"))
            textSize = 16f
            setPadding(dp(10), dp(4), dp(4), dp(4))
            setOnClickListener { dismissAssistantSheet(activeTempImage) }
        }
        header.addView(titleCol)
        header.addView(openAppBtn)
        header.addView(closeBtn)
        card.addView(header)

        // Answer area
        val answerScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(170)
            ).apply { topMargin = dp(8) }
        }
        val answerTv = TextView(this).apply {
            text = "Tap a quick action below or ask anything about what's on your screen."
            setTextColor(Color.parseColor("#E2E8F0"))
            textSize = 13.5f
            setLineSpacing(dp(2).toFloat(), 1.15f)
        }
        answerScroll.addView(answerTv)
        card.addView(answerScroll)

        fun askQuestion(q: String) {
            answerTv.text = "Analyzing screen..."
            serviceScope.launch {
                val (ans, _) = SearchAndOverviewEngine.askAboutScreen(
                    appPackage = appPkg,
                    screenText = screenText,
                    screenImagePath = activeTempImage.orEmpty(),
                    userQuestion = q,
                    apiKey = geminiKey,
                    context = this@FloatingAssistantService,
                    memory = memory
                )
                activeTempImage = null
                subTv.text = appPkg.substringAfterLast('.').ifBlank { "Current Screen" }
                answerTv.text = UniversalFileManager.formatReadable(ans)
            }
        }

        // Quick action chips
        val chipScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        val chipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf(
            "Explain this",
            "Summarize",
            "Suggest reply",
            "Translate to English"
        ).forEach { label ->
            val chip = TextView(this).apply {
                text = label
                setTextColor(Color.WHITE)
                textSize = 12f
                setPadding(dp(12), dp(6), dp(12), dp(6))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#1E293B"))
                    setStroke(dp(1), Color.parseColor("#475569"))
                    cornerRadius = dp(16).toFloat()
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(8) }
                setOnClickListener { askQuestion(label) }
            }
            chipRow.addView(chip)
        }
        chipScroll.addView(chipRow)
        card.addView(chipScroll)

        // Input + Ask + Speak row
        val inputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        val inputEt = EditText(this).apply {
            hint = "Ask about this screen..."
            setHintTextColor(Color.parseColor("#94A3B8"))
            setTextColor(Color.WHITE)
            textSize = 13.5f
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1E293B"))
                cornerRadius = dp(14).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                .apply { rightMargin = dp(8) }
        }
        val speakBtn = Button(this).apply {
            text = "Speak"
            textSize = 11.5f
            setOnClickListener {
                val t = answerTv.text?.toString().orEmpty()
                if (t.isNotBlank()) tts?.speak(t.take(350), TextToSpeech.QUEUE_FLUSH, null, null)
            }
        }
        val askBtn = Button(this).apply {
            text = "Ask"
            textSize = 11.5f
            setOnClickListener {
                val q = inputEt.text?.toString()?.trim().orEmpty()
                    .ifBlank { "Explain and help me with what is on this screen." }
                inputEt.setText("")
                askQuestion(q)
            }
        }
        inputRow.addView(inputEt)
        inputRow.addView(askBtn)
        inputRow.addView(speakBtn)
        card.addView(inputRow)

        val sheetParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = dp(16)
        }

        sheetView = card
        windowManager?.addView(card, sheetParams)
    }

    override fun onDestroy() {
        isRunning = false
        serviceScope.cancel()
        tts?.shutdown()
        dismissAssistantSheet(null)
        bubbleView?.let { runCatching { windowManager?.removeView(it) } }
        bubbleView = null
        super.onDestroy()
    }
}
