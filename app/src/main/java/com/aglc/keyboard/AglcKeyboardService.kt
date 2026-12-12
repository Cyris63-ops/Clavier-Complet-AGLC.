package com.aglc.keyboard

import android.content.ClipData
import android.content.ClipDescription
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
import android.text.Editable
import android.text.TextWatcher
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputContentInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.view.WindowInsetsController
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.emoji2.emojipicker.EmojiPickerView
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.Executors

data class ClipEntry(
    val id: Long = System.nanoTime(),
    val text: String? = null,
    val imagePath: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    var pinned: Boolean = false
)

class AglcKeyboardService : InputMethodService(), TextToSpeech.OnInitListener {

    private lateinit var rootContainer: LinearLayout
    private var mode = "ALPHA" // ALPHA, NUM, NUMPAD, SYM, AGLC, TOOLS, EMOJI, CLIP, EDIT, OCR
    private var translateBarActive = false
    private var srcLangIdx = 0
    private var tgtLangIdx = 1
    private var lastInjectedTranslation = ""
    private var translateInputBuffer = ""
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
    private var partialSpokenLength = 0

    private val clipHistory = mutableListOf<ClipEntry>()
    private var quickBannerClip: ClipEntry? = null
    private var screenshotObserver: ContentObserver? = null
    private var lastDeletedText: String? = null
    private var ocrResultText = ""

    private val handler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private var deleteRunnable: Runnable? = null
    private var rebuildPending = false

    private val prefs by lazy { getSharedPreferences("aglc_prefs", Context.MODE_PRIVATE) }
    private val cleanFont = Typeface.create("sans-serif", Typeface.NORMAL)
    private val lightFont = Typeface.create("sans-serif-light", Typeface.NORMAL)
        private val translateLangs = listOf(
        "Détection auto" to "auto", "Français" to "fr", "Anglais" to "en",
        "Japonais" to "ja", "Espagnol" to "es", "Allemand" to "de",
        "Chinois" to "zh-CN", "Arabe" to "ar", "Portugais" to "pt",
        "Italien" to "it", "Coréen" to "ko", "Russe" to "ru",
        "Néerlandais" to "nl", "Turc" to "tr", "Hindi" to "hi",
        "Swahili" to "sw", "Yoruba" to "yo", "Igbo" to "ig",
        "Haoussa" to "ha", "Lingala" to "ln", "Amharique" to "am",
        "Zoulou" to "zu", "Polonais" to "pl", "Ukrainien" to "uk",
        "Suédois" to "sv", "Grec" to "el", "Hébreu" to "iw",
        "Thaï" to "th", "Vietnamien" to "vi", "Indonésien" to "id",
        "Malais" to "ms", "Persan" to "fa", "Ourdou" to "ur",
        "Bengali" to "bn", "Tamoul" to "ta", "Roumain" to "ro",
        "Tchèque" to "cs", "Hongrois" to "hu", "Danois" to "da",
        "Finnois" to "fi", "Norvégien" to "no"
    )

    private val wordFreq = mutableMapOf<String, Int>()
    private var previousCommittedWord = ""
    private val defaultNextWords = mapOf(
        "je" to listOf("suis", "vais", "veux"),
        "tu" to listOf("es", "vas", "as"),
        "il" to listOf("est", "a", "va"),
        "elle" to listOf("est", "a", "va"),
        "c'est" to listOf("bien", "vrai", "trop"),
        "comment" to listOf("ça", "tu", "faire"),
        "merci" to listOf("beaucoup", "bro", "pour"),
        "bonjour" to listOf("comment", "bro", "à"),
        "salut" to listOf("ça", "bro", "comment")
    )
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
        "óliá'á", "ndɔ́ɔ́", "mɨ̀", "ŋgə̀", "ɓà", "ɗì", "kə́", "tɔ́", "wú", "yá", "ǿ̧", "ɤ̧́"
    )

    override fun onCreate() {
        super.onCreate()
        tts = TextToSpeech(this, this)
        heightScale = prefs.getFloat("height_scale", 1.0f)
        loadClipHistory()

        val rawFreq = prefs.getString("word_freq", "") ?: ""
        for (item in rawFreq.split("|")) {
            val p = item.split(":", limit = 2)
            if (p.size == 2) wordFreq[p[0]] = p[1].toIntOrNull() ?: 1
        }

        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.addPrimaryClipChangedListener {
            if (incognito) return@addPrimaryClipChangedListener
            try {
                val clip = cm.primaryClip ?: return@addPrimaryClipChangedListener
                if (clip.itemCount == 0) return@addPrimaryClipChangedListener
                val item = clip.getItemAt(0)
                val uri = item.uri
                val txt = item.text?.toString()

                if (uri != null) {
                    val cached = copyUriToCache(uri)
                    if (cached != null) {
                        val entry = ClipEntry(imagePath = cached)
                        insertClipEntry(entry)
                        quickBannerClip = entry
                        scheduleRebuild()
                    }
                } else if (!txt.isNullOrBlank()) {
                    clipHistory.removeAll { it.text == txt && !it.pinned }
                    val entry = ClipEntry(text = txt)
                    insertClipEntry(entry)
                    quickBannerClip = entry
                    scheduleRebuild()
                }
            } catch (_: Exception) {}
        }

        screenshotObserver = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                super.onChange(selfChange, uri)
                if (incognito || uri == null) return
                ioExecutor.execute {
                    try {
                        val cached = copyUriToCache(uri)
                        if (cached != null) {
                            handler.post {
                                val entry = ClipEntry(imagePath = cached)
                                insertClipEntry(entry)
                                quickBannerClip = entry
                                scheduleRebuild()
                            }
                        }
                    } catch (_: Exception) {}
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
        private fun copyUriToCache(uri: Uri): String? {
        return try {
            val dir = File(cacheDir, "clips").apply { mkdirs() }
            val outFile = File(dir, "clip_${System.currentTimeMillis()}.jpg")
            contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(outFile).use { output ->
                    input.copyTo(output)
                }
            }
            if (outFile.exists() && outFile.length() > 0) outFile.absolutePath else null
        } catch (_: Exception) {
            null
        }
    }

    private fun saveClipHistory() {
        try {
            val arr = JSONArray()
            for (c in clipHistory) {
                val obj = JSONObject().apply {
                    put("id", c.id)
                    if (c.text != null) put("text", c.text)
                    if (c.imagePath != null) put("imagePath", c.imagePath)
                    put("createdAt", c.createdAt)
                    put("pinned", c.pinned)
                }
                arr.put(obj)
            }
            prefs.edit().putString("clip_history_json", arr.toString()).apply()
        } catch (_: Exception) {}
    }

    private fun loadClipHistory() {
        clipHistory.clear()
        try {
            val raw = prefs.getString("clip_history_json", "[]") ?: "[]"
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val imgPath = if (o.has("imagePath")) o.getString("imagePath") else null
                if (imgPath != null && !File(imgPath).exists()) continue
                clipHistory.add(
                    ClipEntry(
                        id = o.optLong("id", System.nanoTime()),
                        text = if (o.has("text")) o.getString("text") else null,
                        imagePath = imgPath,
                        createdAt = o.optLong("createdAt", System.currentTimeMillis()),
                        pinned = o.optBoolean("pinned", false)
                    )
                )
            }
            purgeExpiredClips()
        } catch (_: Exception) {}
    }

    private fun purgeExpiredClips() {
        val expireMinutes = prefs.getInt("clip_expire_min", 10)
        if (expireMinutes <= 0) return
        val cutoff = System.currentTimeMillis() - (expireMinutes * 60_000L)
        val removed = clipHistory.removeAll { !it.pinned && it.createdAt < cutoff }
        if (removed) saveClipHistory()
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
        saveClipHistory()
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

        // Synchroniser la barre système du bas (globe + flèche) avec la couleur du thème
        try {
            window?.window?.let { win ->
                win.navigationBarColor = colors[0]
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val isLight = prefs.getString("theme", "gboard") == "light"
                    win.insetsController?.setSystemBarsAppearance(
                        if (isLight) WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS else 0,
                        WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                    )
                }
            }
        } catch (_: Exception) {}

        if (translateBarActive) {
            rootContainer.addView(buildLiveTranslateBar(colors, alpha))
        } else {
            rootContainer.addView(buildTopSuggestionBar(colors, alpha))
        }

        // Barre 2 : Diacritiques AGLC uniquement dans les modes de saisie texte
        if (mode in listOf("ALPHA", "AGLC", "NUM", "SYM")) {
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
                    background = makeRoundedBg(colors[2], alpha, 16f)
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
        }

        val screenW = resources.displayMetrics.widthPixels
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            val pad = if (floatingMode) 48 else 0
            setPadding(pad, 0, pad, 0)
            gravity = when (oneHandMode) {
                1 -> Gravity.START
                2 -> Gravity.END
                else -> Gravity.CENTER_HORIZONTAL
            }
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        if (oneHandMode == 2) wrapper.addView(makeOneHandSideBar(colors, false))

        val targetW = if (oneHandMode == 0) ViewGroup.LayoutParams.MATCH_PARENT else (screenW * 0.80f).toInt()
        val mainPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(6, 4, 6, 12)
            layoutParams = LinearLayout.LayoutParams(targetW, ViewGroup.LayoutParams.WRAP_CONTENT)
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
            "OCR" -> buildOcrPanel(mainPanel, colors, alpha)
        }

        wrapper.addView(mainPanel)
        if (oneHandMode == 1) wrapper.addView(makeOneHandSideBar(colors, true))
        rootContainer.addView(wrapper)
    }
        private fun buildTopSuggestionBar(colors: IntArray, alpha: Int): LinearLayout {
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
                text = if (banner.imagePath != null) "Insérer la capture / image" else (banner.text ?: "")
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
        return topBar
    }

        private fun buildLiveTranslateBar(colors: IntArray, alpha: Int): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(8, 6, 8, 6)
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val backBtn = TextView(this).apply {
            text = "←"
            textSize = 18f
            setTextColor(colors[4])
            setPadding(14, 6, 14, 6)
            setOnClickListener {
                translateBarActive = false
                translateInputBuffer = ""
                lastInjectedTranslation = ""
                scheduleRebuild()
            }
        }
        val srcBtn = TextView(this).apply {
            text = "${translateLangs[srcLangIdx].first} ▾"
            textSize = 12f
            typeface = cleanFont
            gravity = Gravity.CENTER
            setTextColor(colors[4])
            background = makeRoundedBg(colors[2], alpha, 16f)
            setPadding(12, 10, 12, 10)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { showLangPickerDialog(isSource = true) }
        }
        val swapBtn = TextView(this).apply {
            text = "⇄"
            textSize = 16f
            setTextColor(colors[4])
            setPadding(12, 6, 12, 6)
            setOnClickListener {
                if (srcLangIdx != 0) {
                    val tmp = srcLangIdx
                    srcLangIdx = tgtLangIdx
                    tgtLangIdx = tmp
                    scheduleRebuild()
                }
            }
        }
        val tgtBtn = TextView(this).apply {
            text = "${translateLangs[tgtLangIdx].first} ▾"
            textSize = 12f
            typeface = cleanFont
            gravity = Gravity.CENTER
            setTextColor(colors[4])
            background = makeRoundedBg(colors[2], alpha, 16f)
            setPadding(12, 10, 12, 10)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { showLangPickerDialog(isSource = false) }
        }
        header.addView(backBtn); header.addView(srcBtn); header.addView(swapBtn); header.addView(tgtBtn)
        box.addView(header)

        val inputCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = makeRoundedBg(colors[1], alpha, 20f)
            setPadding(18, 12, 14, 12)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(6, 8, 6, 2)
            }
        }
        val draftTv = TextView(this).apply {
            text = if (translateInputBuffer.isEmpty()) "Écris ici pour traduire en direct..." else "$translateInputBuffer|"
            textSize = 14f
            typeface = cleanFont
            setTextColor(if (translateInputBuffer.isEmpty()) Color.parseColor("#9AA0A6") else colors[4])
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val clearBtn = TextView(this).apply {
            text = "✕"
            textSize = 14f
            setTextColor(Color.parseColor("#9AA0A6"))
            setPadding(12, 4, 6, 4)
            setOnClickListener {
                translateInputBuffer = ""
                lastInjectedTranslation = ""
                scheduleRebuild()
            }
        }
        inputCard.addView(draftTv)
        if (translateInputBuffer.isNotEmpty()) inputCard.addView(clearBtn)
        box.addView(inputCard)
        return box
    }

    private fun showLangPickerDialog(isSource: Boolean) {
        try {
            val names = translateLangs.map { it.first }.toTypedArray()
            val checked = if (isSource) srcLangIdx else tgtLangIdx
            val dlg = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(if (isSource) "Traduire depuis" else "Traduire en")
                .setSingleChoiceItems(names, checked) { dialog, which ->
                    if (isSource) srcLangIdx = which else tgtLangIdx = if (which == 0) 1 else which
                    dialog.dismiss()
                    scheduleRebuild()
                }
                .create()
            dlg.window?.let { w ->
                w.setType(WindowManager.LayoutParams.TYPE_APPLICATION_ATTACHED_DIALOG)
                w.attributes.token = rootContainer.windowToken
            }
            dlg.show()
        } catch (_: Exception) {
            if (isSource) srcLangIdx = (srcLangIdx + 1) % translateLangs.size
            else tgtLangIdx = ((tgtLangIdx + 1) % translateLangs.size).coerceAtLeast(1)
            scheduleRebuild()
        }
    }

        private fun buildAlphaLayout(panel: LinearLayout, colors: IntArray, alpha: Int) {
        val r1 = listOf(
            "a" to "1", "z" to "2", "e" to "3", "r" to "4", "t" to "5",
            "y" to "6", "u" to "7", "i" to "8", "o" to "9", "p" to "0",
            "ɛ" to "ɛɛ", "'" to "\""
        )
        val r2 = listOf(
            "q" to "@", "s" to "#", "d" to "$", "f" to "_", "g" to "&",
            "h" to "-", "j" to "+", "k" to "(", "l" to ")", "m" to "/",
            "ə" to "əə", "ɔ" to "ɔɔ"
        )
        val r3 = listOf(
            "w" to "*", "x" to "!", "c" to "ç", "v" to ":", "b" to ";",
            "n" to "?", "ŋ" to "ɲ", "ɓ" to "ɗ", "ɤ" to "ø"
        )
        panel.addView(buildKeyRow(r1, colors, alpha))
        panel.addView(buildKeyRow(r2, colors, alpha))

        val row3View = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val shiftLabel = when (shiftState) { 2 -> "⇪"; 1 -> "⬆"; else -> "⇧" }
        row3View.addView(makeSpecialKey(shiftLabel, 1.35f, colors, alpha, shiftState > 0) {
            shiftState = (shiftState + 1) % 3
            scheduleRebuild()
        })
        for ((ch, sub) in r3) {
            val disp = if (shiftState > 0) ch.uppercase() else ch
            val subDisp = if (shiftState > 0) sub.uppercase() else sub
            row3View.addView(makeCharKey(disp, subDisp, 1f, colors, alpha))
        }
        row3View.addView(makeBackspaceKey(1.35f, colors, alpha))
        panel.addView(row3View)
        panel.addView(buildBottomRow(colors, alpha))
    }

    private fun buildNumLayout(panel: LinearLayout, colors: IntArray, alpha: Int) {
        val r1 = listOf("1" to "¹", "2" to "²", "3" to "³", "4" to "⁴", "5" to "⁵", "6" to "⁶", "7" to "⁷", "8" to "⁸", "9" to "⁹", "0" to "⁰")
        val r2 = listOf("@" to "", "#" to "№", "$" to "€", "_" to "—", "&" to "", "-" to "–", "+" to "±", "(" to "[", ")" to "]", "/" to "\\")
        panel.addView(buildKeyRow(r1, colors, alpha))
        panel.addView(buildKeyRow(r2, colors, alpha))

        val r3View = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        r3View.addView(makeSpecialKey("=\\<", 1.4f, colors, alpha, false) { mode = "SYM"; scheduleRebuild() })
        for (ch in listOf("*", "\"", "'", ":", ";", "!", "?")) r3View.addView(makeCharKey(ch, "", 1f, colors, alpha))
        r3View.addView(makeBackspaceKey(1.4f, colors, alpha))
        panel.addView(r3View)
        panel.addView(buildBottomRow(colors, alpha, isNum = true))
    }

    private fun buildSymLayout(panel: LinearLayout, colors: IntArray, alpha: Int) {
        val r1 = listOf("~" to "", "`" to "", "|" to "", "•" to "", "√" to "", "π" to "", "÷" to "", "×" to "", "§" to "", "∆" to "")
        val r2 = listOf("£" to "", "¢" to "", "€" to "", "¥" to "", "^" to "", "°" to "", "=" to "≠", "{" to "", "}" to "", "\\" to "")
        panel.addView(buildKeyRow(r1, colors, alpha))
        panel.addView(buildKeyRow(r2, colors, alpha))

        val r3View = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        r3View.addView(makeSpecialKey("?123", 1.4f, colors, alpha, false) { mode = "NUM"; scheduleRebuild() })
        for (ch in listOf("%", "©", "®", "™", "✓", "[", "]")) r3View.addView(makeCharKey(ch, "", 1f, colors, alpha))
        r3View.addView(makeBackspaceKey(1.4f, colors, alpha))
        panel.addView(r3View)
        panel.addView(buildBottomRow(colors, alpha, isNum = true))
    }

    private fun buildNumpadLayout(panel: LinearLayout, colors: IntArray, alpha: Int) {
        val rows = listOf(
            listOf("+" to 0.9f, "1" to 1.3f, "2" to 1.3f, "3" to 1.3f, "%" to 0.9f),
            listOf("-" to 0.9f, "4" to 1.3f, "5" to 1.3f, "6" to 1.3f, "␣" to 0.9f),
            listOf("*" to 0.9f, "7" to 1.3f, "8" to 1.3f, "9" to 1.3f, "⌫" to 0.9f)
        )
        for (row in rows) {
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for ((lbl, w) in row) {
                when (lbl) {
                    "␣" -> line.addView(makeSpecialKey("␣", w, colors, alpha, false) { commitChar(" ") })
                    "⌫" -> line.addView(makeBackspaceKey(w, colors, alpha))
                    else -> line.addView(makeCharKey(lbl, "", w, colors, alpha))
                }
            }
            panel.addView(line)
        }
        val btm = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btm.addView(makeSpecialKey("ABC", 1.1f, colors, alpha, false) { mode = "ALPHA"; scheduleRebuild() })
        btm.addView(makeCharKey(",", "", 0.9f, colors, alpha))
        btm.addView(makeSpecialKey("!?#", 1.1f, colors, alpha, false) { mode = "NUM"; scheduleRebuild() })
        btm.addView(makeCharKey("0", "", 1.5f, colors, alpha))
        btm.addView(makeCharKey("=", "", 0.9f, colors, alpha))
        btm.addView(makeCharKey(".", "", 0.9f, colors, alpha))
        btm.addView(makeSpecialKey("⏎", 1.2f, colors, alpha, true) { sendEnter() })
        panel.addView(btm)
    }

    private fun buildAglcLayout(panel: LinearLayout, colors: IntArray, alpha: Int) {
        val r1 = listOf("ə" to "əə", "ɛ" to "ɛɛ", "ø" to "øø", "ɔ" to "ɔɔ", "ɤ" to "ɤɤ", "ɨ" to "ɨɨ", "ʉ" to "ʉʉ", "ɑ" to "ɑɑ", "æ" to "œ", "ʔ" to "'")
        val r2 = listOf("ɓ" to "Ƃ", "ɗ" to "Ɗ", "ŋ" to "Ŋ", "ɲ" to "Ɲ", "ɣ" to "Ɣ", "ƴ" to "Ƴ", "ʃ" to "Ʃ", "ʒ" to "Ʒ", "ʋ" to "Ʋ", "ɽ" to "Ɽ")
        val r3 = listOf("ø̧" to "ǿ̧", "ɤ̧" to "ɤ̧́", "ə̧" to "ə̧́", "ɔ̧" to "ɔ̧́", "ɛ̧" to "ɛ̧́", "ɨ̧" to "ɨ̧́", "ʉ̧" to "ʉ̧́", "ɑ̧" to "ɑ̧́")
        panel.addView(buildKeyRow(r1, colors, alpha))
        panel.addView(buildKeyRow(r2, colors, alpha))

        val r3View = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val shiftLabel = when (shiftState) { 2 -> "⇪"; 1 -> "⬆"; else -> "⇧" }
        r3View.addView(makeSpecialKey(shiftLabel, 1.3f, colors, alpha, shiftState > 0) {
            shiftState = (shiftState + 1) % 3
            scheduleRebuild()
        })
        for ((ch, sub) in r3) {
            val disp = if (shiftState > 0) ch.uppercase() else ch
            r3View.addView(makeCharKey(disp, sub, 1f, colors, alpha))
        }
        r3View.addView(makeBackspaceKey(1.3f, colors, alpha))
        panel.addView(r3View)
        panel.addView(buildBottomRow(colors, alpha))
    }
        private fun buildToolsPanel(panel: LinearLayout, colors: IntArray, alpha: Int) {
        val page0 = listOf(
            listOf("Taille +" to "HEIGHT_UP", "Taille -" to "HEIGHT_DOWN"),
            listOf("Paramètres" to "SETTINGS", "Flottant" to "FLOAT"),
            listOf("Thème" to "SETTINGS", "Édition <I>" to "EDIT")
        )
        val page1 = listOf(
            listOf("Une main" to "ONEHAND", "GIF / Stickers" to "GIF_OPEN"),
            listOf("Traduire" to "TRANSLATE", "Scanner OCR" to "OCR"),
            listOf("Langue suiv." to "LANG", "Annuler" to "UNDO")
        )
        val rows = if (toolsPage == 0) page0 else page1

        for (row in rows) {
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; weightSum = 2f }
            for ((lbl, act) in row) {
                val pill = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = makeRoundedBg(colors[1], alpha, 28f)
                    setPadding(24, 22, 24, 22)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        setMargins(8, 8, 8, 8)
                    }
                    setOnClickListener {
                        feedback()
                        when (act) {
                            "HEIGHT_UP" -> {
                                heightScale = (heightScale + 0.1f).coerceAtMost(1.45f)
                                prefs.edit().putFloat("height_scale", heightScale).apply()
                                scheduleRebuild()
                            }
                            "HEIGHT_DOWN" -> {
                                heightScale = (heightScale - 0.1f).coerceAtLeast(0.75f)
                                prefs.edit().putFloat("height_scale", heightScale).apply()
                                scheduleRebuild()
                            }
                            "FLOAT" -> { floatingMode = !floatingMode; scheduleRebuild() }
                            "EDIT" -> { mode = "EDIT"; scheduleRebuild() }
                            "ONEHAND" -> { oneHandMode = (oneHandMode + 1) % 3; scheduleRebuild() }
                            "GIF_OPEN" -> { mode = "EMOJI"; emojiTab = "GIF"; scheduleRebuild() }
                            "TRANSLATE" -> {
                                translateBarActive = !translateBarActive
                                mode = "ALPHA"
                                scheduleRebuild()
                            }
                            "OCR" -> { mode = "OCR"; runOcrOnLatestImage(); scheduleRebuild() }
                            "LANG" -> (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
                            "UNDO" -> {
                                val restored = lastDeletedText
                                if (!restored.isNullOrEmpty()) {
                                    currentInputConnection?.commitText(restored, 1)
                                    lastDeletedText = null
                                }
                            }
                            "SETTINGS" -> startActivity(Intent(this@AglcKeyboardService, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                    }
                }
                val icon = ImageView(this).apply {
                    setImageDrawable(makeVectorIcon(act, colors[4]))
                    layoutParams = LinearLayout.LayoutParams(44, 44).apply { setMargins(0, 0, 18, 0) }
                }
                val tv = TextView(this).apply {
                    text = lbl
                    textSize = 14f
                    typeface = cleanFont
                    setTextColor(colors[4])
                }
                pill.addView(icon)
                pill.addView(tv)
                line.addView(pill)
            }
            panel.addView(line)
        }

        val navRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        navRow.addView(makeSpecialKey("Page ${toolsPage + 1}/2", 1f, colors, alpha, false) {
            toolsPage = (toolsPage + 1) % 2; scheduleRebuild()
        })
        navRow.addView(makeSpecialKey("Privé: ${if (incognito) "ON" else "OFF"}", 1f, colors, alpha, incognito) {
            incognito = !incognito; scheduleRebuild()
        })
        navRow.addView(makeSpecialKey("ABC", 1f, colors, alpha, true) { mode = "ALPHA"; scheduleRebuild() })
        panel.addView(navRow)
    }

    private fun runOcrOnLatestImage() {
        val latestImg = clipHistory.firstOrNull { it.imagePath != null }?.imagePath
        if (latestImg == null) {
            ocrResultText = "Aucune capture d'écran ou image récente trouvée dans le presse-papiers."
            return
        }
        ocrResultText = "Analyse OCR hors-ligne en cours..."
        try {
            val file = File(latestImg)
            val image = InputImage.fromFilePath(this, Uri.fromFile(file))
            val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            recognizer.process(image)
                .addOnSuccessListener { visionText ->
                    ocrResultText = visionText.text.ifBlank { "Aucun texte détecté sur cette image." }
                    scheduleRebuild()
                }
                .addOnFailureListener {
                    ocrResultText = "Impossible de lire le texte de cette image."
                    scheduleRebuild()
                }
        } catch (_: Exception) {
            ocrResultText = "Erreur d'ouverture de l'image."
        }
    }

    private fun buildOcrPanel(panel: LinearLayout, colors: IntArray, alpha: Int) {
        val info = TextView(this).apply {
            text = "Scanner OCR (texte extrait de ta dernière capture) :"
            textSize = 13f; typeface = cleanFont; setTextColor(colors[4]); setPadding(12, 8, 12, 8)
        }
        val outBox = TextView(this).apply {
            text = ocrResultText.ifEmpty { "Appuie sur « Scanner » pour lire ta dernière capture." }
            textSize = 14f; typeface = cleanFont; setTextColor(colors[4])
            background = makeRoundedBg(colors[1], alpha, 18f)
            setPadding(20, 20, 20, 20)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 240).apply { setMargins(8, 6, 8, 12) }
        }
        panel.addView(info); panel.addView(outBox)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(makeSpecialKey("Insérer le texte", 1.3f, colors, alpha, true) {
            if (ocrResultText.isNotBlank()) currentInputConnection?.commitText(ocrResultText, 1)
        })
        row.addView(makeSpecialKey("Rescanner", 1f, colors, alpha, false) { runOcrOnLatestImage(); scheduleRebuild() })
        row.addView(makeSpecialKey("ABC", 0.7f, colors, alpha, false) { mode = "ALPHA"; scheduleRebuild() })
        panel.addView(row)
    }

    private fun buildTextEditPanel(panel: LinearLayout, colors: IntArray, alpha: Int) {
        val r1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; weightSum = 3f }
        r1.addView(makeSpecialKey("Tout sélect.", 1f, colors, alpha, false) { currentInputConnection?.performContextMenuAction(android.R.id.selectAll) })
        r1.addView(makeSpecialKey("↑", 1f, colors, alpha, false) { sendDownUpKeyEvents(KeyEvent.KEYCODE_DPAD_UP) })
        r1.addView(makeSpecialKey("Copier", 1f, colors, alpha, false) { currentInputConnection?.performContextMenuAction(android.R.id.copy) })

        val r2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; weightSum = 3f }
        r2.addView(makeSpecialKey("←", 1f, colors, alpha, false) { sendDownUpKeyEvents(KeyEvent.KEYCODE_DPAD_LEFT) })
        r2.addView(makeSpecialKey("↓", 1f, colors, alpha, false) { sendDownUpKeyEvents(KeyEvent.KEYCODE_DPAD_DOWN) })
        r2.addView(makeSpecialKey("→", 1f, colors, alpha, false) { sendDownUpKeyEvents(KeyEvent.KEYCODE_DPAD_RIGHT) })

        val r3 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; weightSum = 3f }
        r3.addView(makeSpecialKey("Couper", 1f, colors, alpha, false) { currentInputConnection?.performContextMenuAction(android.R.id.cut) })
        r3.addView(makeSpecialKey("Coller", 1f, colors, alpha, false) { currentInputConnection?.performContextMenuAction(android.R.id.paste) })
        r3.addView(makeSpecialKey("ABC", 1f, colors, alpha, true) { mode = "ALPHA"; scheduleRebuild() })

        panel.addView(r1); panel.addView(r2); panel.addView(r3)
    }
        private fun buildEmojiPanel(panel: LinearLayout, colors: IntArray, alpha: Int) {
        val box = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 560)
        }
        when (emojiTab) {
            "EMOJI" -> {
                try {
                    val themedCtx = ContextThemeWrapper(this, com.google.android.material.R.style.Theme_Material3_Dark)
                    val picker = EmojiPickerView(themedCtx).apply {
                        emojiGridColumns = 9
                        setOnEmojiPickedListener { item -> feedback(); commitChar(item.emoji) }
                    }
                    box.addView(picker)
                } catch (_: Exception) {
                    box.addView(TextView(this).apply { text = "Emojis prêts"; setTextColor(colors[4]); gravity = Gravity.CENTER })
                }
            }
            "KAOMOJI" -> {
                val scroll = ScrollView(this)
                val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                val kaomojis = listOf(
                    listOf("¯\\_(ツ)_/¯", "(╯°□°）╯︵ ┻━┻", "(づ｡◕‿‿◕｡)づ"),
                    listOf("(⌐■_■)", "ʕ•ᴥ•ʔ", "(ಥ﹏ಥ)"),
                    listOf("(ง'̀-'́)ง", "(｡♥‿♥｡)", "(¬_¬ )"),
                    listOf("ᕙ(⇀‸↼‶)ᕗ", "(☞ﾟヮﾟ)☞", "UwU")
                )
                for (row in kaomojis) {
                    val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; weightSum = 3f }
                    for (k in row) {
                        line.addView(TextView(this).apply {
                            text = k; textSize = 13f; typeface = cleanFont; gravity = Gravity.CENTER
                            setTextColor(colors[4]); background = makeRoundedBg(colors[1], alpha, 16f)
                            setPadding(4, 22, 4, 22)
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(4, 4, 4, 4) }
                            setOnClickListener { feedback(); commitChar(k) }
                        })
                    }
                    list.addView(line)
                }
                scroll.addView(list); box.addView(scroll)
            }
            "GIF", "STICKER" -> {
                val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(12, 8, 12, 8) }
                val searchRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                val qInput = EditText(this).apply {
                    hint = if (emojiTab == "GIF") "Rechercher un GIF..." else "Rechercher un Sticker..."
                    setTextColor(colors[4]); setHintTextColor(Color.GRAY); textSize = 13f
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                val resScroll = ScrollView(this)
                val resList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                resScroll.addView(resList)

                val goBtn = makeSpecialKey("OK", 0.3f, colors, alpha, true) {
                    val apiKey = prefs.getString("giphy_api_key", "") ?: ""
                    if (apiKey.isBlank()) {
                        resList.removeAllViews()
                        resList.addView(TextView(this).apply {
                            text = "Ajoute ta clé API Giphy gratuite dans Paramètres !"
                            setTextColor(colors[4]); setPadding(12, 20, 12, 20)
                        })
                        return@makeSpecialKey
                    }
                    val term = qInput.text.toString().trim().ifEmpty { "trending" }
                    val endpoint = if (emojiTab == "GIF") "gifs" else "stickers"
                    resList.removeAllViews()
                    resList.addView(TextView(this).apply { text = "Chargement..."; setTextColor(colors[4]) })
                    ioExecutor.execute {
                        try {
                            val enc = URLEncoder.encode(term, "UTF-8")
                            val url = if (term == "trending")
                                "https://giphy.com"
                            else
                                "https://giphy.com"
                            val arr = JSONObject(URL(url).readText()).getJSONArray("data")
                            handler.post {
                                resList.removeAllViews()
                                for (i in 0 until arr.length()) {
                                    val obj = arr.getJSONObject(i)
                                    val title = obj.optString("title", "Animation #${i + 1}")
                                    val gifUrl = obj.getJSONObject("images").getJSONObject("fixed_height").getString("url")
                                    resList.addView(TextView(this).apply {
                                        text = "▶ $title"
                                        textSize = 13f; setTextColor(colors[4])
                                        background = makeRoundedBg(colors[1], alpha, 16f)
                                        setPadding(16, 16, 16, 16)
                                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 4, 0, 4) }
                                        setOnClickListener { feedback(); commitChar("$gifUrl ") }
                                    })
                                }
                            }
                        } catch (_: Exception) {
                            handler.post { resList.removeAllViews(); resList.addView(TextView(this).apply { text = "Erreur réseau Giphy"; setTextColor(colors[4]) }) }
                        }
                    }
                }
                searchRow.addView(qInput); searchRow.addView(goBtn)
                col.addView(searchRow); col.addView(resScroll); box.addView(col)
            }
        }
        panel.addView(box)

                val btm = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val hSmall = 86
        fun miniTab(lbl: String, w: Float, act: Boolean, click: () -> Unit): TextView {
            return makeSpecialKey(lbl, w, colors, alpha, act, click).apply {
                layoutParams = LinearLayout.LayoutParams(0, hSmall, w).apply { setMargins(4, 4, 4, 4) }
            }
        }
        btm.addView(miniTab("ABC", 1.1f, false) { mode = "ALPHA"; scheduleRebuild() })
        btm.addView(miniTab("😊", 1f, emojiTab == "EMOJI") { emojiTab = "EMOJI"; scheduleRebuild() })
        btm.addView(miniTab("GIF", 1f, emojiTab == "GIF") { emojiTab = "GIF"; scheduleRebuild() })
        btm.addView(miniTab("🖼️", 1f, emojiTab == "STICKER") { emojiTab = "STICKER"; scheduleRebuild() })
        btm.addView(miniTab(":-)", 1f, emojiTab == "KAOMOJI") { emojiTab = "KAOMOJI"; scheduleRebuild() })
        btm.addView(makeBackspaceKey(1.1f, colors, alpha).apply {
            layoutParams = LinearLayout.LayoutParams(0, hSmall, 1.1f).apply { setMargins(4, 4, 4, 4) }
        })
        panel.addView(btm)
    }
                private fun buildClipboardPanel(panel: LinearLayout, colors: IntArray, alpha: Int) {
        purgeExpiredClips()
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(12, 8, 12, 10)
        }
        header.addView(TextView(this).apply {
            text = "←  Presse-papiers"
            textSize = 15f
            typeface = cleanFont
            setTextColor(colors[4])
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { feedback(); mode = "ALPHA"; scheduleRebuild() }
        })
        header.addView(TextView(this).apply {
            text = "Vider"
            textSize = 12f
            setTextColor(Color.parseColor("#F28B82"))
            setPadding(14, 6, 14, 6)
            setOnClickListener {
                feedback()
                clipHistory.removeAll { !it.pinned }
                saveClipHistory()
                scheduleRebuild()
            }
        })
        panel.addView(header)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 460)
        }
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        if (clipHistory.isEmpty()) {
            grid.addView(TextView(this).apply {
                text = "Presse-papiers vide. Copie du texte ou une image, ou prends une capture d'écran !"
                textSize = 13f; typeface = cleanFont; setTextColor(colors[4]); setPadding(20, 40, 20, 40)
            })
        } else {
            val items = clipHistory.toList()
            for (i in items.indices step 2) {
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; weightSum = 2f }
                for (j in 0..1) {
                    val entry = items.getOrNull(i + j)
                    if (entry == null) {
                        row.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
                        continue
                    }
                    val card = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        background = makeRoundedBg(colors[1], alpha, 22f)
                        setPadding(16, 14, 16, 14)
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                            setMargins(6, 6, 6, 6)
                        }
                        setOnClickListener { feedback(); pasteClipEntry(entry) }
                    }
                    if (entry.imagePath != null) {
                        val thumb = ImageView(this).apply {
                            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 170).apply {
                                setMargins(0, 0, 0, 8)
                            }
                            scaleType = ImageView.ScaleType.CENTER_CROP
                            try { setImageBitmap(BitmapFactory.decodeFile(entry.imagePath)) } catch (_: Exception) {}
                        }
                        card.addView(thumb)
                    } else {
                        card.addView(TextView(this).apply {
                            text = entry.text ?: ""
                            maxLines = 4
                            minLines = 3
                            textSize = 13f
                            typeface = cleanFont
                            setTextColor(colors[4])
                        })
                    }
                    val actions = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.END
                        setPadding(0, 8, 0, 0)
                    }
                    actions.addView(TextView(this).apply {
                        text = if (entry.pinned) "📌" else "Épingler"
                        textSize = 11f
                        setTextColor(Color.parseColor("#8AB4F8"))
                        setPadding(8, 4, 14, 4)
                        setOnClickListener {
                            feedback()
                            entry.pinned = !entry.pinned
                            clipHistory.sortByDescending { it.pinned }
                            saveClipHistory()
                            scheduleRebuild()
                        }
                    })
                    actions.addView(TextView(this).apply {
                        text = "✕"
                        textSize = 13f
                        setTextColor(Color.parseColor("#F28B82"))
                        setPadding(8, 4, 4, 4)
                        setOnClickListener {
                            feedback()
                            clipHistory.remove(entry)
                            saveClipHistory()
                            scheduleRebuild()
                        }
                    })
                    card.addView(actions)
                    row.addView(card)
                }
                grid.addView(row)
            }
        }
        scroll.addView(grid)
        panel.addView(scroll)
    }

    private fun pasteClipEntry(entry: ClipEntry) {
        val ic = currentInputConnection ?: return
        if (entry.text != null) {
            ic.commitText(entry.text, 1)
        } else if (entry.imagePath != null) {
            try {
                val file = File(entry.imagePath)
                val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
                val info = InputContentInfo(uri, ClipDescription("Image", arrayOf("image/jpeg", "image/png")), null)
                val ok = ic.commitContent(info, 1, null)
                if (!ok) {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newUri(contentResolver, "Image", uri))
                    ic.performContextMenuAction(android.R.id.paste)
                }
            } catch (_: Exception) {}
        }
    }

    private fun buildKeyRow(keys: List<Pair<String, String>>, colors: IntArray, alpha: Int): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        for ((ch, sub) in keys) {
            val disp = if (shiftState > 0 && ch.length == 1 && ch[0].isLetter()) ch.uppercase() else ch
            val subDisp = if (shiftState > 0 && sub.isNotEmpty() && sub[0].isLetter()) sub.uppercase() else sub
            row.addView(makeCharKey(disp, subDisp, 1f, colors, alpha))
        }
        return row
    }

    private fun buildBottomRow(colors: IntArray, alpha: Int, isNum: Boolean = false): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        if (isNum) {
            row.addView(makeSpecialKey("ABC", 1.25f, colors, alpha, false) { mode = "ALPHA"; scheduleRebuild() })
            row.addView(makeSpecialKey("1234", 1.15f, colors, alpha, false) { mode = "NUMPAD"; scheduleRebuild() })
        } else {
            row.addView(makeSpecialKey("?123", 1.25f, colors, alpha, false) { mode = "NUM"; scheduleRebuild() })
            row.addView(makeSpecialKey("AGLC", 1.25f, colors, alpha, mode == "AGLC") {
                mode = if (mode == "AGLC") "ALPHA" else "AGLC"
                scheduleRebuild()
            })
        }
        row.addView(makeCharKey(",", "😊", 0.85f, colors, alpha).apply {
            setOnLongClickListener { feedback(); mode = "EMOJI"; scheduleRebuild(); true }
        })
        row.addView(makeSpaceKey(4.6f, colors, alpha))
        row.addView(makeCharKey(".", "!", 0.85f, colors, alpha))
        row.addView(makeSpecialKey("⏎", 1.35f, colors, alpha, true) { sendEnter() })
        return row
    }
        private fun makeCharKey(label: String, subLabel: String, weight: Float, colors: IntArray, alpha: Int): View {
        val frame = FrameLayout(this).apply {
            background = makeRoundedBg(colors[1], alpha, 22f)
            elevation = 3f
            layoutParams = LinearLayout.LayoutParams(0, (124 * heightScale).toInt(), weight).apply { setMargins(4, 6, 4, 6) }
        }
        val mainTv = TextView(this).apply {
            text = label; textSize = if (label.length > 1) 15f else 20f; typeface = lightFont
            setTextColor(colors[4]); gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        frame.addView(mainTv)
        if (subLabel.isNotEmpty()) {
            val subTv = TextView(this).apply {
                text = subLabel; textSize = 9.5f; typeface = cleanFont
                setTextColor(Color.parseColor("#9AA0A6")); gravity = Gravity.TOP or Gravity.END
                setPadding(0, 4, 7, 0)
                layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            }
            frame.addView(subTv)
        }
        frame.setOnClickListener { feedback(); commitChar(label) }
        if (subLabel.isNotEmpty()) frame.setOnLongClickListener { feedback(); commitChar(subLabel); true }
        return frame
    }

    private fun makeSpecialKey(label: String, weight: Float, colors: IntArray, alpha: Int, accent: Boolean, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label; textSize = if (label.length > 2) 13f else 17f; typeface = cleanFont
            setTextColor(colors[4]); gravity = Gravity.CENTER
            background = makeRoundedBg(if (accent) colors[3] else colors[2], alpha, 22f)
            elevation = 3f
            layoutParams = LinearLayout.LayoutParams(0, (124 * heightScale).toInt(), weight).apply { setMargins(4, 6, 4, 6) }
            setOnClickListener { feedback(); onClick() }
        }
    }

    private fun makeVectorButton(type: String, tintColor: Int, onClick: () -> Unit): ImageView {
        return ImageView(this).apply {
            setImageDrawable(makeVectorIcon(type, tintColor))
            setPadding(18, 12, 18, 12)
            layoutParams = LinearLayout.LayoutParams(82, 74)
            setOnClickListener { feedback(); onClick() }
        }
    }

        private fun makeVectorIcon(type: String, color: Int): Drawable {
        return object : Drawable() {
            private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color; style = Paint.Style.STROKE; strokeWidth = 3.2f
                strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
            }
            override fun draw(c: Canvas) {
                val cx = bounds.width() / 2f; val cy = bounds.height() / 2f
                when (type) {
                    "GRID" -> {
                        val r = 6f
                        c.drawRect(cx - 13, cy - 13, cx - 13 + r * 2, cy - 13 + r * 2, p)
                        c.drawRect(cx + 2, cy - 13, cx + 2 + r * 2, cy - 13 + r * 2, p)
                        c.drawRect(cx - 13, cy + 2, cx - 13 + r * 2, cy + 2 + r * 2, p)
                        c.drawRect(cx + 2, cy + 2, cx + 2 + r * 2, cy + 2 + r * 2, p)
                    }
                    "CLIP" -> {
                        c.drawRect(cx - 11, cy - 13, cx + 11, cy + 14, p)
                        c.drawRect(cx - 5, cy - 17, cx + 5, cy - 11, p)
                    }
                    "MIC", "MIC_ON" -> {
                        c.drawRoundRect(cx - 6, cy - 15, cx + 6, cy + 3, 6f, 6f, p)
                        c.drawArc(cx - 12, cy - 8, cx + 12, cy + 10, 0f, 180f, false, p)
                        c.drawLine(cx, cy + 10, cx, cy + 17, p)
                    }
                    "HEIGHT_UP", "HEIGHT_DOWN" -> {
                        c.drawRect(cx - 14, cy - 11, cx + 14, cy + 11, p)
                        c.drawLine(cx, cy - 6, cx, cy + 6, p)
                        if (type == "HEIGHT_UP") c.drawLine(cx - 6, cy, cx + 6, cy, p)
                    }
                    "SETTINGS" -> {
                        c.drawCircle(cx, cy, 7f, p)
                        c.drawCircle(cx, cy, 14f, p)
                    }
                    "FLOAT" -> {
                        c.drawRoundRect(cx - 15, cy - 12, cx + 15, cy + 8, 5f, 5f, p)
                        c.drawLine(cx - 6, cy + 14, cx + 6, cy + 14, p)
                    }
                    "EDIT" -> {
                        c.drawLine(cx - 10, cy - 7, cx - 16, cy, p); c.drawLine(cx - 16, cy, cx - 10, cy + 7, p)
                        c.drawLine(cx, cy - 11, cx, cy + 11, p)
                        c.drawLine(cx + 10, cy - 7, cx + 16, cy, p); c.drawLine(cx + 16, cy, cx + 10, cy + 7, p)
                    }
                    "ONEHAND" -> {
                        c.drawRect(cx - 12, cy - 15, cx + 12, cy + 15, p)
                        c.drawRect(cx - 3, cy - 2, cx + 12, cy + 15, p)
                    }
                    "GIF_OPEN" -> c.drawRoundRect(cx - 15, cy - 11, cx + 15, cy + 11, 6f, 6f, p)
                    "TRANSLATE" -> {
                        c.drawRect(cx - 15, cy - 13, cx + 2, cy + 4, p)
                        c.drawRect(cx - 2, cy - 4, cx + 15, cy + 13, p)
                    }
                    "OCR" -> {
                        c.drawLine(cx - 14, cy - 6, cx - 14, cy - 14, p); c.drawLine(cx - 14, cy - 14, cx - 6, cy - 14, p)
                        c.drawLine(cx + 6, cy - 14, cx + 14, cy - 14, p); c.drawLine(cx + 14, cy - 14, cx + 14, cy - 6, p)
                        c.drawLine(cx - 14, cy + 6, cx - 14, cy + 14, p); c.drawLine(cx - 14, cy + 14, cx - 6, cy + 14, p)
                        c.drawLine(cx + 6, cy + 14, cx + 14, cy + 14, p); c.drawLine(cx + 14, cy + 14, cx + 14, cy + 6, p)
                    }
                    "LANG" -> {
                        c.drawCircle(cx, cy, 14f, p)
                        c.drawLine(cx - 14, cy, cx + 14, cy, p)
                        c.drawLine(cx, cy - 14, cx, cy + 14, p)
                    }
                    "UNDO" -> {
                        c.drawArc(cx - 12, cy - 8, cx + 12, cy + 12, 180f, 180f, false, p)
                        c.drawLine(cx - 12, cy + 2, cx - 17, cy - 4, p)
                        c.drawLine(cx - 12, cy + 2, cx - 6, cy - 4, p)
                    }
                    else -> c.drawCircle(cx, cy, 12f, p)
                }
            }
            override fun setAlpha(a: Int) { p.alpha = a }
            override fun setColorFilter(cf: ColorFilter?) { p.colorFilter = cf }
            @Deprecated("Deprecated")
            override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
        }
    }

    private fun makeOneHandSideBar(colors: IntArray, isLeft: Boolean): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(8, 8, 8, 8)
            addView(makeSpecialKey("⛶", 1f, colors, 255, false) { oneHandMode = 0; scheduleRebuild() })
            addView(makeSpecialKey(if (isLeft) "→" else "←", 1f, colors, 255, false) {
                oneHandMode = if (isLeft) 2 else 1; scheduleRebuild()
            })
        }
    }

    private fun makeSpaceKey(weight: Float, colors: IntArray, alpha: Int): TextView {
        var downX = 0f; var moved = false; var lastSpaceTime = 0L
        return TextView(this).apply {
            text = "AGLC • FR/EN"; textSize = 12f; typeface = cleanFont
            setTextColor(Color.parseColor("#9AA0A6")); gravity = Gravity.CENTER
            background = makeRoundedBg(colors[1], alpha, 22f); elevation = 3f
            layoutParams = LinearLayout.LayoutParams(0, (124 * heightScale).toInt(), weight).apply { setMargins(4, 6, 4, 6) }
            setOnTouchListener { _, ev ->
                when (ev.action) {
                    MotionEvent.ACTION_DOWN -> { downX = ev.x; moved = false; true }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = ev.x - downX
                        if (kotlin.math.abs(dx) > 28f) {
                            moved = true; downX = ev.x; feedback()
                            sendDownUpKeyEvents(if (dx > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT)
                        }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!moved) {
                            feedback()
                            val now = System.currentTimeMillis()
                            val before = currentInputConnection?.getTextBeforeCursor(2, 0)?.toString() ?: ""
                            if (now - lastSpaceTime < 350 && before.endsWith(" ") && before.length >= 2 && before[0].isLetterOrDigit()) {
                                currentInputConnection?.deleteSurroundingText(1, 0)
                                currentInputConnection?.commitText(". ", 1)
                                if (shiftState == 0) shiftState = 1
                            } else {
                                commitChar(" ")
                            }
                            lastSpaceTime = now
                        }
                        true
                    }
                    else -> false
                }
            }
        }
    }
        private fun makeBackspaceKey(weight: Float, colors: IntArray, alpha: Int): TextView {
        return TextView(this).apply {
            text = "⌫"; textSize = 18f; typeface = cleanFont; setTextColor(colors[4]); gravity = Gravity.CENTER
            background = makeRoundedBg(colors[2], alpha, 22f); elevation = 3f
            layoutParams = LinearLayout.LayoutParams(0, (124 * heightScale).toInt(), weight).apply { setMargins(4, 6, 4, 6) }
            setOnTouchListener { _, ev ->
                when (ev.action) {
                    MotionEvent.ACTION_DOWN -> {
                        feedback()
                        deleteOneChar()
                        deleteRunnable = object : Runnable {
                            override fun run() { deleteOneChar(); handler.postDelayed(this, 65) }
                        }
                        handler.postDelayed(deleteRunnable!!, 380)
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        deleteRunnable?.let { handler.removeCallbacks(it) }
                        scheduleRebuild()
                        true
                    }
                    else -> false
                }
            }
        }
    }

        private fun deleteOneChar() {
        val ic = currentInputConnection ?: return
        if (translateBarActive && translateInputBuffer.isNotEmpty()) {
            translateInputBuffer = translateInputBuffer.dropLast(1)
            if (translateInputBuffer.isEmpty()) {
                if (lastInjectedTranslation.isNotEmpty()) {
                    ic.deleteSurroundingText(lastInjectedTranslation.length, 0)
                    lastInjectedTranslation = ""
                }
            } else {
                triggerLiveTranslation()
            }
            scheduleRebuild()
            return
        }
        val selected = ic.getSelectedText(0)?.toString()
        if (!selected.isNullOrEmpty()) {
            lastDeletedText = selected
            ic.commitText("", 1)
            return
        }
        val before = ic.getTextBeforeCursor(1, 0)?.toString() ?: ""
        if (before.isNotEmpty()) {
            lastDeletedText = before + (lastDeletedText ?: "")
            ic.deleteSurroundingText(1, 0)
        }
    }

    private fun commitChar(ch: String) {
        val ic = currentInputConnection ?: return
        if (translateBarActive) {
            translateInputBuffer += ch
            if (shiftState == 1) shiftState = 0
            triggerLiveTranslation()
            scheduleRebuild()
            return
        }
        if (ch == " " || ch == "." || ch == "," || ch == "!" || ch == "?") {
            learnCurrentWord()
        }
        ic.commitText(ch, 1)
        if (shiftState == 1) shiftState = 0
        scheduleRebuild()
    }

    private fun triggerLiveTranslation() {
        val raw = translateInputBuffer.trim()
        if (raw.isEmpty()) return
        val sl = translateLangs[srcLangIdx].second
        val tl = translateLangs[tgtLangIdx].second
        ioExecutor.execute {
            try {
                val q = URLEncoder.encode(raw, "UTF-8")
                val url = URL("https://translate.googleapis.com"/translate_a/single?client=${"gtx"}&sl=$sl&tl=$tl&dt=t&q=$q)
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", "Mozilla/5.0")
                    connectTimeout = 5000
                    readTimeout = 5000
                }
                val body = conn.inputStream.bufferedReader().readText()
                val arr = JSONArray(body).getJSONArray(0)
                val sb = StringBuilder()
                for (i in 0 until arr.length()) sb.append(arr.getJSONArray(i).getString(0))
                val translated = sb.toString().trim()
                if (translated.isNotEmpty()) {
                    handler.post {
                        val ic = currentInputConnection ?: return@post
                        if (lastInjectedTranslation.isNotEmpty()) {
                            ic.deleteSurroundingText(lastInjectedTranslation.length, 0)
                        }
                        val out = if (translateInputBuffer.endsWith(" ")) "$translated " else translated
                        ic.commitText(out, 1)
                        lastInjectedTranslation = out
                    }
                }
            } catch (_: Exception) {}
        }
    }
        private fun learnCurrentWord() {
        if (incognito) return
        val w = getCurrentWordPrefix().trim().lowercase()
        if (w.length >= 2) {
            previousCommittedWord = w
            wordFreq[w] = (wordFreq[w] ?: 0) + 1
            val encoded = wordFreq.entries.sortedByDescending { it.value }.take(150).joinToString("|") { "${it.key}:${it.value}" }
            prefs.edit().putString("word_freq", encoded).apply()
        }
    }

    private fun applyCombining(comb: String) {
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(1, 0)?.toString() ?: ""
        if (before.isNotEmpty()) ic.commitText(comb, 1)
    }

    private fun stripLastDiacritic() {
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(1, 0)?.toString() ?: ""
        if (before.isNotEmpty() && Character.getType(before[0]) == Character.NON_SPACING_MARK.toInt()) {
            ic.deleteSurroundingText(1, 0)
        }
    }

    private fun sendEnter() {
        learnCurrentWord()
        val ic = currentInputConnection ?: return
        ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
        ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
    }

    private fun getCurrentWordPrefix(): String {
        val before = currentInputConnection?.getTextBeforeCursor(30, 0)?.toString() ?: return ""
        val idx = before.indexOfLast { it.isWhitespace() }
        return if (idx == -1) before else before.substring(idx + 1)
    }

    private fun computeSuggestions(): List<String> {
        val prefix = getCurrentWordPrefix()
        if (prefix.isEmpty()) {
            val next = defaultNextWords[previousCommittedWord]
            if (next != null) return next
            val topFreq = wordFreq.entries.sortedByDescending { it.value }.map { it.key }.take(3)
            if (topFreq.size == 3) return topFreq
            return listOf("Bonjour", "C'est", "Óliá'á")
        }
        val low = prefix.lowercase()
        val shortcuts = mutableMapOf<String, String>()
        val raw = prefs.getString("custom_shortcuts", "aglc=Alphabet Général des Langues Camerounaises|ol=Óliá'á") ?: ""
        for (entry in raw.split("|")) {
            val p = entry.split("=", limit = 2)
            if (p.size == 2 && p[0].isNotBlank()) shortcuts[p[0]] = p[1]
        }
        val res = mutableListOf<String>()
        shortcuts[low]?.let { res.add(it) }
        val sortedPool = wordFreq.entries.sortedByDescending { it.value }.map { it.key } + baseWords
        for (w in sortedPool) {
            if (w.startsWith(low) && w != low && !res.contains(w)) {
                val formatted = if (prefix[0].isUpperCase()) w.replaceFirstChar { it.uppercase() } else w
                res.add(formatted)
                if (res.size >= 3) break
            }
        }
        if (res.isEmpty()) res.add(prefix)
        return res.take(3)
    }

    private fun acceptSuggestion(word: String) {
        val ic = currentInputConnection ?: return
        val prefix = getCurrentWordPrefix()
        if (prefix.isNotEmpty()) ic.deleteSurroundingText(prefix.length, 0)
        ic.commitText("$word ", 1)
        previousCommittedWord = word.lowercase()
        wordFreq[previousCommittedWord] = (wordFreq[previousCommittedWord] ?: 0) + 1
        scheduleRebuild()
    }

        private fun toggleVoiceInput() {
        if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "Autorise le microphone dans l'appli Clavier AGLC !", Toast.LENGTH_LONG).show()
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        if (isListening) {
            speechRecognizer?.stopListening()
            currentInputConnection?.finishComposingText()
            isListening = false
            scheduleRebuild()
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            Toast.makeText(this, "Reconnaissance vocale indisponible", Toast.LENGTH_SHORT).show()
            return
        }
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(p: Bundle?) { isListening = true; scheduleRebuild() }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(r: Float) {}
                override fun onBufferReceived(b: ByteArray?) {}
                override fun onEndOfSpeech() { isListening = false; scheduleRebuild() }
                override fun onError(e: Int) {
                    isListening = false
                    currentInputConnection?.finishComposingText()
                    scheduleRebuild()
                }
                override fun onPartialResults(p: Bundle?) {
                    val partial = p?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: return
                    if (partial.isNotEmpty()) {
                        currentInputConnection?.setComposingText(partial, 1)
                    }
                }
                override fun onResults(results: Bundle?) {
                    isListening = false
                    val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (!spoken.isNullOrBlank()) {
                        currentInputConnection?.commitText("$spoken ", 1)
                    } else {
                        currentInputConnection?.finishComposingText()
                    }
                    scheduleRebuild()
                }
                override fun onEvent(t: Int, p: Bundle?) {}
            })
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "fr-FR")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        }
        speechRecognizer?.startListening(intent)
    }

    private fun makeRoundedBg(color: Int, alpha: Int, radiusDp: Float): GradientDrawable {
        val r = color and 0x00FFFFFF or (alpha shl 24)
        return GradientDrawable().apply {
            setColor(r)
            cornerRadius = radiusDp
        }
    }
}
