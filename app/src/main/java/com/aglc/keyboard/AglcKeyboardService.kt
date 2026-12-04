package com.aglc.keyboard

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.graphics.*
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.media.AudioManager
import android.net.Uri
import android.os.*
import android.provider.MediaStore
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputContentInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*
import androidx.emoji2.emojipicker.EmojiPickerView
import org.json.JSONObject
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.Executors

data class ClipEntry(
    val id: Long = System.nanoTime(),
    val text: String? = null,
    val imageUri: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    var pinned: Boolean = false
)

class AglcKeyboardService : InputMethodService(), TextToSpeech.OnInitListener {

    private lateinit var rootContainer: LinearLayout
    private var mode = "ALPHA" // ALPHA, NUM, NUMPAD, SYM, AGLC, TOOLS, EMOJI, CLIP, EDIT, TRANSLATE
    private var toolsPage = 0
    private var emojiTab = "EMOJI" // EMOJI, GIF, STICKER, KAOMOJI
    private var shiftState = 1 // 0=min, 1=Maj, 2=CapsLock
    private var oneHandMode = 0 // 0=Normal, 1=Gauche, 2=Droite
    private var floatingMode = false
    private var incognito = false
    private var heightScale = 1.0f

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var speechRecognizer: SpeechRecognizer? = null
    private var isListening = false

    private val clipHistory = mutableListOf<ClipEntry>()
    private var quickBannerClip: ClipEntry? = null
    private var screenshotObserver: ContentObserver? = null
    private var lastDeletedText: String? = null

    private val handler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private var deleteRunnable: Runnable? = null
    private var rebuildPending = false

    private val prefs by lazy { getSharedPreferences("aglc_prefs", Context.MODE_PRIVATE) }
    private val cleanFont = Typeface.create("sans-serif", Typeface.NORMAL)
    private val lightFont = Typeface.create("sans-serif-light", Typeface.NORMAL)

    private val learnedWords = mutableSetOf<String>()
    private val baseWords = listOf(
        "bonjour", "bonsoir", "salut", "coucou", "merci", "beaucoup", "de", "rien",
        "comment", "ça", "va", "bien", "super", "oui", "non", "peut-être", "toujours",
        "jamais", "maintenant", "demain", "hier", "aujourd'hui", "pourquoi", "parce",
        "que", "qui", "quoi", "quand", "où", "quel", "quelle", "quels", "quelles",
        "avec", "sans", "dans", "pour", "sur", "sous", "entre", "vers", "chez", "par",
        "je", "tu", "il", "elle", "on", "nous", "vous", "ils", "elles", "moi", "toi",
        "suis", "es", "est", "sommes", "êtes", "sont", "ai", "as", "a", "avons", "avez", "ont",
        "faire", "fait", "fais", "aller", "vais", "vas", "allons", "allez", "vont",
        "dire", "dis", "dit", "voir", "vois", "voit", "savoir", "sais", "sait",
        "pouvoir", "peux", "peut", "vouloir", "veux", "veut", "devoir", "dois", "doit",
        "c'est", "j'ai", "l'homme", "l'enfant", "l'école", "d'accord", "qu'est-ce", "n'est",
        "s'il", "te", "plaît", "vraiment", "aussi", "encore", "déjà", "trop", "très",
        "hello", "hi", "thanks", "thank", "you", "good", "morning", "night", "what", "how",
        "cameroun", "yaoundé", "douala", "bafoussam", "bamenda", "garoua", "maroua",
        "ghomálá'", "ewondo", "duala", "fulfulde", "basaa", "fe'efe'e", "medumba",
        "mbə̀lì", "ndɔ́ɔ́", "mɨ̀", "ŋgə̀", "ɓà", "ɗì", "kə́", "tɔ́", "wú", "yá", "ǿ̧", "ɤ̧́"
    )

    override fun onCreate() {
        super.onCreate()
        tts = TextToSpeech(this, this)
        val savedLearned = prefs.getStringSet("learned_words", emptySet()) ?: emptySet()
        learnedWords.addAll(savedLearned)

        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.addPrimaryClipChangedListener {
            if (incognito) return@addPrimaryClipChangedListener
            val clip = cm.primaryClip ?: return@addPrimaryClipChangedListener
            if (clip.itemCount == 0) return@addPrimaryClipChangedListener
            val item = clip.getItemAt(0)
            val uri = item.uri
            val txt = item.text?.toString()

            if (uri != null) {
                val entry = ClipEntry(imageUri = uri.toString())
                clipHistory.removeAll { it.imageUri == uri.toString() && !it.pinned }
                insertClipEntry(entry)
                quickBannerClip = entry
                scheduleRebuild()
            } else if (!txt.isNullOrBlank()) {
                clipHistory.removeAll { it.text == txt && !it.pinned }
                val entry = ClipEntry(text = txt)
                insertClipEntry(entry)
                quickBannerClip = entry
                scheduleRebuild()
            }
        }

        screenshotObserver = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                super.onChange(selfChange, uri)
                if (incognito || uri == null) return
                val uStr = uri.toString()
                if (uStr.contains("images/media")) {
                    val entry = ClipEntry(imageUri = uStr)
                    clipHistory.removeAll { it.imageUri == uStr && !it.pinned }
                    insertClipEntry(entry)
                    quickBannerClip = entry
                    scheduleRebuild()
                }
            }
        }
        try {
            contentResolver.registerContentObserver(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                true,
                screenshotObserver!!
            )
        } catch (_: Exception) {}
    }

    private fun purgeExpiredClips() {
        val expireMinutes = prefs.getInt("clip_expire_min", 10)
        if (expireMinutes <= 0) return
        val cutoff = System.currentTimeMillis() - (expireMinutes * 60_000L)
        clipHistory.removeAll { !it.pinned && it.createdAt < cutoff }
        val banner = quickBannerClip
        if (banner != null && !banner.pinned && banner.createdAt < cutoff) {
            quickBannerClip = null
        }
    }

    private fun insertClipEntry(entry: ClipEntry) {
        purgeExpiredClips()
        val firstUnpinned = clipHistory.indexOfFirst { !it.pinned }
        if (firstUnpinned == -1) clipHistory.add(entry) else clipHistory.add(firstUnpinned, entry)
        while (clipHistory.size > 25) {
            val lastIdx = clipHistory.indexOfLast { !it.pinned }
            if (lastIdx != -1) clipHistory.removeAt(lastIdx) else break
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
        screenshotObserver?.let { contentResolver.unregisterContentObserver(it) }
        ioExecutor.shutdown()
        super.onDestroy()
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        purgeExpiredClips()
        shiftState = 1
        mode = "ALPHA"
        scheduleRebuild()
    }

    override fun onCreateInputView(): View {
        rootContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        rebuildKeyboardNow()
        return rootContainer
    }

    private fun scheduleRebuild() {
        if (rebuildPending) return
        rebuildPending = true
        handler.post {
            rebuildPending = false
            rebuildKeyboardNow()
        }
    }
        private fun getThemeColors(): IntArray {
        return when (prefs.getString("theme", "gboard")) {
            "dark" -> intArrayOf(
                Color.parseColor("#0D0E12"),
                Color.parseColor("#1E2028"),
                Color.parseColor("#16181F"),
                Color.parseColor("#007A5E"),
                Color.parseColor("#F1F3F4")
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
                Color.parseColor("#DCE2E6"),
                Color.parseColor("#1A73E8"),
                Color.parseColor("#202124")
            )
            else -> intArrayOf(
                Color.parseColor("#1B1B1F"),
                Color.parseColor("#2E3038"),
                Color.parseColor("#23252C"),
                Color.parseColor("#4C8DF6"),
                Color.parseColor("#E3E3E3")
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
        try {
            if (prefs.getBoolean("haptic_enabled", true)) {
                val ms = prefs.getInt("haptic_ms", 16).toLong()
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
                am.playSoundEffect(AudioManager.FX_KEY_CLICK, 0.5f)
            }
        } catch (_: Exception) {}
    }
        private fun rebuildKeyboardNow() {
        if (!::rootContainer.isInitialized) return
        rootContainer.removeAllViews()
        applyBackgroundAndAlpha()

        val colors = getThemeColors()
        val alpha = if (!prefs.getString("wallpaper_uri", null).isNullOrEmpty()) {
            prefs.getInt("key_alpha", 215)
        } else 255

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(8, 8, 8, 4)
        }
        topBar.addView(makeVectorButton("GRID", colors[4]) {
            mode = if (mode == "TOOLS") "ALPHA" else "TOOLS"
            scheduleRebuild()
        })

        val banner = quickBannerClip
        if (banner != null) {
            val pill = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = makeRoundedBg(colors[2], alpha, 20f)
                setPadding(16, 8, 12, 8)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(6, 0, 6, 0)
                }
            }
            val lbl = TextView(this).apply {
                text = if (banner.imageUri != null) "Insérer la capture / image" else (banner.text ?: "")
                textSize = 13f
                typeface = cleanFont
                maxLines = 1
                setTextColor(colors[4])
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    feedback()
                    pasteClipEntry(banner)
                    quickBannerClip = null
                    scheduleRebuild()
                }
            }
            val closeBtn = TextView(this).apply {
                text = "✕"
                textSize = 13f
                setTextColor(Color.parseColor("#9AA0A6"))
                setPadding(14, 4, 8, 4)
                setOnClickListener {
                    quickBannerClip = null
                    scheduleRebuild()
                }
            }
            pill.addView(lbl)
            pill.addView(closeBtn)
            topBar.addView(pill)
        } else {
            val suggestRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                weightSum = 3f
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val suggestions = computeSuggestions()
            for (i in 0 until 3) {
                val word = suggestions.getOrNull(i) ?: ""
                val tv = TextView(this).apply {
                    text = word
                    textSize = 14f
                    typeface = cleanFont
                    maxLines = 1
                    gravity = Gravity.CENTER
                    setTextColor(colors[4])
                    setPadding(6, 12, 6, 12)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    setOnClickListener {
                        if (word.isNotEmpty()) {
                            feedback()
                            acceptSuggestion(word)
                        }
                    }
                }
                suggestRow.addView(tv)
            }
            topBar.addView(suggestRow)
        }

        topBar.addView(makeVectorButton("CLIP", colors[4]) {
            mode = if (mode == "CLIP") "ALPHA" else "CLIP"
            scheduleRebuild()
        })
        topBar.addView(makeVectorButton(if (isListening) "MIC_ON" else "MIC", if (isListening) Color.RED else colors[4]) {
            toggleVoiceInput()
        })
        rootContainer.addView(topBar)

        val diacriticBar = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(8, 2, 8, 6)
        }
        val diaRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val diacritics = listOf(
            "◌̧" to "\u0327", "◌́" to "\u0301", "◌̀" to "\u0300",
            "◌̂" to "\u0302", "◌̌" to "\u030C", "◌̄" to "\u0304",
            "◌̈" to "\u0308", "ʔ" to "ʔ", "⌫́" to "STRIP_ACCENT"
        )
        for ((label, code) in diacritics) {
            val chip = TextView(this).apply {
                text = label
                textSize = 17f
                typeface = cleanFont
                gravity = Gravity.CENTER
                setTextColor(colors[4])
                background = makeRoundedBg(colors[2], alpha, 14f)
                setPadding(24, 9, 24, 9)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(4, 0, 4, 0) }
                setOnClickListener {
                    feedback()
                    when (code) {
                        "STRIP_ACCENT" -> stripLastDiacritic()
                        "ʔ" -> commitChar("ʔ")
                        else -> applyCombining(code)
                    }
                }
            }
            diaRow.addView(chip)
        }
        diacriticBar.addView(diaRow)
        rootContainer.addView(diacriticBar)

        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            val pad = if (floatingMode) 48 else 0
            setPadding(pad, 0, pad, 0)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        if (oneHandMode == 1) wrapper.addView(makeOneHandSideBar(colors, true))

        val mainPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(6, 4, 6, 12)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        when (mode) {
            "ALPHA" -> buildAlphaLayout(mainPanel, colors, alpha)
            "NUM" -> buildNumLayout(mainPanel, colors, alpha)
            "NUMPAD" -> buildNumpadLayout(mainPanel, colors, alpha)
            "SYM" -> buildSymLayout(mainPanel, colors, alpha)
            "AGLC" -> buildAglcLayout(mainPanel, colors, alpha)
            "TOOLS" -> buildToolsPanel(mainPanel, colors, alpha)
            "EMOJI" -> buildEmojiPanel(mainPanel, colors, alpha)
            "CLIP" -> buildClipboardPanel(mainPanel, colors, alpha)
            "EDIT" -> buildTextEditPanel(mainPanel, colors, alpha)
            "TRANSLATE" -> buildTranslatePanel(mainPanel, colors, alpha)
        }

        wrapper.addView(mainPanel)
        if (oneHandMode == 2) wrapper.addView(makeOneHandSideBar(colors, false))
        rootContainer.addView(wrapper)
        }
        
