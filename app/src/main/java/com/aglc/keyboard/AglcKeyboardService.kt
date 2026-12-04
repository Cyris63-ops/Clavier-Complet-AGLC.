package com.aglc.keyboard

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*
import java.util.Locale

class AglcKeyboardService : InputMethodService(), TextToSpeech.OnInitListener {

    private lateinit var rootContainer: LinearLayout
    private lateinit var topBar: LinearLayout
    private lateinit var diacriticBar: HorizontalScrollView
    private lateinit var mainPanel: LinearLayout

    private var mode = "ALPHA" // ALPHA, NUM, NUMPAD, SYM, AGLC, TOOLS, EMOJI, CLIP, EDIT
    private var shiftState = 1 // 0=min, 1=Maj, 2=CapsLock
    private var oneHandMode = 0 // 0=Normal, 1=Droite, 2=Gauche
    private var incognito = false
    private var heightScale = 1.0f

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var speechRecognizer: SpeechRecognizer? = null
    private var isListening = false

    private val clipHistory = mutableListOf<String>()
    private val handler = Handler(Looper.getMainLooper())
    private var deleteRunnable: Runnable? = null

    private val prefs by lazy { getSharedPreferences("aglc_prefs", Context.MODE_PRIVATE) }

    private val commonWords = listOf(
        "bonjour", "bonsoir", "salut", "merci", "beaucoup", "comment", "ça", "va",
        "bien", "oui", "non", "peut-être", "toujours", "jamais", "maintenant",
        "demain", "hier", "aujourd'hui", "pourquoi", "parce", "que", "quand",
        "avec", "sans", "dans", "pour", "sur", "sous", "entre", "vers", "chez",
        "je", "tu", "il", "elle", "on", "nous", "vous", "ils", "elles",
        "suis", "es", "est", "sommes", "êtes", "sont", "ai", "as", "a", "avons", "avez", "ont",
        "c'est", "j'ai", "l'homme", "l'enfant", "d'accord", "qu'est-ce", "n'est",
        "cameroun", "yaoundé", "douala", "bafoussam", "ghomálá'", "ewondo", "duala", "fulfulde",
        "mbə̀lì", "ndɔ́ɔ́", "mɨ̀", "ŋgə̀", "ɓà", "ɗì", "kə́", "tɔ́", "wú", "yá"
    )

    override fun onCreate() {
        super.onCreate()
        tts = TextToSpeech(this, this)
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.addPrimaryClipChangedListener {
            if (!incognito) {
                val txt = cm.primaryClip?.getItemAt(0)?.text?.toString()
                if (!txt.isNullOrBlank()) {
                    clipHistory.remove(txt)
                    clipHistory.add(0, txt)
                    if (clipHistory.size > 15) clipHistory.removeAt(clipHistory.lastIndex)
                }
            }
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale.FRENCH
            ttsReady = true
        }
    }

    override fun onDestroy() {
        tts?.shutdown()
        speechRecognizer?.destroy()
        super.onDestroy()
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        shiftState = 1
        mode = "ALPHA"
        rebuildKeyboard()
    }

    override fun onCreateInputView(): View {
        rootContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        rebuildKeyboard()
        return rootContainer
    }

    private fun getThemeColors(): IntArray {
        // [bg, keyBg, specialBg, accentBg, textColor]
        return when (prefs.getString("theme", "dark")) {
            "gboard" -> intArrayOf(
                Color.parseColor("#1B1B1F"),
                Color.parseColor("#2E3038"),
                Color.parseColor("#23252C"),
                Color.parseColor("#A8C7FA"),
                Color.WHITE
            )
            "cameroon" -> intArrayOf(
                Color.parseColor("#0F1D18"),
                Color.parseColor("#1A332A"),
                Color.parseColor("#13261F"),
                Color.parseColor("#007A5E"),
                Color.parseColor("#FCD116")
            )
            "light" -> intArrayOf(
                Color.parseColor("#ECEFF1"),
                Color.parseColor("#FFFFFF"),
                Color.parseColor("#CFD8DC"),
                Color.parseColor("#1976D2"),
                Color.parseColor("#212121")
            )
            else -> intArrayOf(
                Color.parseColor("#121318"),
                Color.parseColor("#252832"),
                Color.parseColor("#1B1D24"),
                Color.parseColor("#007A5E"),
                Color.WHITE
            )
        }
    }

    private fun applyBackgroundAndAlpha() {
        val colors = getThemeColors()
        val wallStr = prefs.getString("wallpaper_uri", null)
        if (!wallStr.isNullOrEmpty()) {
            try {
                val uri = Uri.parse(wallStr)
                contentResolver.openInputStream(uri)?.use { stream ->
                    val bmp = BitmapFactory.decodeStream(stream)
                    if (bmp != null) {
                        rootContainer.background = BitmapDrawable(resources, bmp)
                        return
                    }
                }
            } catch (_: Exception) {}
        }
        rootContainer.setBackgroundColor(colors[0])
    }

    private fun feedback() {
        if (prefs.getBoolean("haptic_enabled", true)) {
            val ms = prefs.getInt("haptic_ms", 18).toLong()
            val vib = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vib.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                vib.vibrate(ms)
            }
        }
        if (prefs.getBoolean("sound_enabled", false)) {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.playSoundEffect(AudioManager.FX_KEY_CLICK, 0.6f)
        }
    }
    
