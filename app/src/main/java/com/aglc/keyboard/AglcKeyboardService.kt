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
    
    private fun rebuildKeyboard() {
        if (!::rootContainer.isInitialized) return
        rootContainer.removeAllViews()
        applyBackgroundAndAlpha()

        val colors = getThemeColors()
        val alpha = if (!prefs.getString("wallpaper_uri", null).isNullOrEmpty()) {
            prefs.getInt("key_alpha", 215)
        } else 255

        // Barre 1 : Outils Gboard + 3 Suggestions + Micro
        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(8, 8, 8, 4)
        }
        topBar.addView(makeIconChip("⋮⋮", colors) {
            mode = if (mode == "TOOLS") "ALPHA" else "TOOLS"
            rebuildKeyboard()
        })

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

        topBar.addView(makeIconChip(if (isListening) "🔴" else "🎤", colors) {
            toggleVoiceInput()
        })
        rootContainer.addView(topBar)

        // Barre 2 : Diacritiques AGLC combinables + Gomme à accent + Coup de glotte
        diacriticBar = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(8, 2, 8, 6)
        }
        val diaRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val diacritics = listOf(
            "◌̧" to "\u0327",
            "◌́" to "\u0301",
            "◌̀" to "\u0300",
            "◌̂" to "\u0302",
            "◌̌" to "\u030C",
            "◌̄" to "\u0304",
            "◌̈" to "\u0308",
            "ʔ" to "ʔ",
            "⌫́" to "STRIP_ACCENT"
        )
        for ((label, code) in diacritics) {
            val chip = TextView(this).apply {
                text = label
                textSize = 17f
                gravity = Gravity.CENTER
                setTextColor(colors[4])
                background = makeRoundedBg(colors[2], alpha, 16f)
                setPadding(24, 10, 24, 10)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(5, 0, 5, 0) }
                setOnClickListener {
                    feedback()
                    if (code == "STRIP_ACCENT") stripLastDiacritic()
                    else if (code == "ʔ") commitChar("ʔ")
                    else applyCombining(code)
                }
            }
            diaRow.addView(chip)
        }
        diacriticBar.addView(diaRow)
        rootContainer.addView(diacriticBar)

        // Conteneur principal (avec support mode une main)
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        if (oneHandMode == 1) {
            wrapper.addView(makeOneHandSideBar(colors, true))
        }

        mainPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(6, 4, 6, 12)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        when (mode) {
            "ALPHA" -> buildAlphaLayout(colors, alpha)
            "NUM" -> buildNumLayout(colors, alpha)
            "NUMPAD" -> buildNumpadLayout(colors, alpha)
            "SYM" -> buildSymLayout(colors, alpha)
            "AGLC" -> buildAglcLayout(colors, alpha)
            "TOOLS" -> buildToolsPanel(colors, alpha)
            "EMOJI" -> buildEmojiPanel(colors, alpha)
            "CLIP" -> buildClipboardPanel(colors, alpha)
            "EDIT" -> buildTextEditPanel(colors, alpha)
        }

        wrapper.addView(mainPanel)
        if (oneHandMode == 2) {
            wrapper.addView(makeOneHandSideBar(colors, false))
        }
        rootContainer.addView(wrapper)
    }

    private fun buildAlphaLayout(colors: IntArray, alpha: Int) {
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

        mainPanel.addView(buildKeyRow(r1, colors, alpha))
        mainPanel.addView(buildKeyRow(r2, colors, alpha))

        val row3View = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val shiftLabel = when (shiftState) { 2 -> "⇪"; 1 -> "⬆"; else -> "⇧" }
        row3View.addView(makeSpecialKey(shiftLabel, 1.35f, colors, alpha, shiftState > 0) {
            shiftState = (shiftState + 1) % 3
            rebuildKeyboard()
        })
        for ((ch, sub) in r3) {
            val disp = if (shiftState > 0) ch.uppercase() else ch
            val subDisp = if (shiftState > 0) sub.uppercase() else sub
            row3View.addView(makeCharKey(disp, subDisp, 1f, colors, alpha))
        }
        row3View.addView(makeBackspaceKey(1.35f, colors, alpha))
        mainPanel.addView(row3View)

        mainPanel.addView(buildBottomRow(colors, alpha))
    }
        private var emojiTab = "EMOJI" // EMOJI, KAOMOJI, GIF

    private fun buildNumLayout(colors: IntArray, alpha: Int) {
        val r1 = listOf("1" to "¹", "2" to "²", "3" to "³", "4" to "⁴", "5" to "⁵", "6" to "⁶", "7" to "⁷", "8" to "⁸", "9" to "⁹", "0" to "⁰")
        val r2 = listOf("@" to "", "#" to "№", "$" to "€", "_" to "—", "&" to "", "-" to "–", "+" to "±", "(" to "[", ")" to "]", "/" to "\\")
        mainPanel.addView(buildKeyRow(r1, colors, alpha))
        mainPanel.addView(buildKeyRow(r2, colors, alpha))

        val r3View = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        r3View.addView(makeSpecialKey("=\\<", 1.4f, colors, alpha, false) { mode = "SYM"; rebuildKeyboard() })
        for (ch in listOf("*", "\"", "'", ":", ";", "!", "?")) {
            r3View.addView(makeCharKey(ch, "", 1f, colors, alpha))
        }
        r3View.addView(makeBackspaceKey(1.4f, colors, alpha))
        mainPanel.addView(r3View)

        mainPanel.addView(buildBottomRow(colors, alpha, isNum = true))
    }

    private fun buildSymLayout(colors: IntArray, alpha: Int) {
        val r1 = listOf("~" to "", "`" to "", "|" to "", "•" to "", "√" to "", "π" to "", "÷" to "", "×" to "", "§" to "", "∆" to "")
        val r2 = listOf("£" to "", "¢" to "", "€" to "", "¥" to "", "^" to "", "°" to "", "=" to "≠", "{" to "", "}" to "", "\\" to "")
        mainPanel.addView(buildKeyRow(r1, colors, alpha))
        mainPanel.addView(buildKeyRow(r2, colors, alpha))

        val r3View = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        r3View.addView(makeSpecialKey("?123", 1.4f, colors, alpha, false) { mode = "NUM"; rebuildKeyboard() })
        for (ch in listOf("%", "©", "®", "™", "✓", "[", "]")) {
            r3View.addView(makeCharKey(ch, "", 1f, colors, alpha))
        }
        r3View.addView(makeBackspaceKey(1.4f, colors, alpha))
        mainPanel.addView(r3View)

        mainPanel.addView(buildBottomRow(colors, alpha, isNum = true))
    }

    private fun buildNumpadLayout(colors: IntArray, alpha: Int) {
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
            mainPanel.addView(line)
        }
        val btm = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btm.addView(makeSpecialKey("ABC", 1.1f, colors, alpha, false) { mode = "ALPHA"; rebuildKeyboard() })
        btm.addView(makeCharKey(",", "", 0.9f, colors, alpha))
        btm.addView(makeSpecialKey("!?#", 1.1f, colors, alpha, false) { mode = "NUM"; rebuildKeyboard() })
        btm.addView(makeCharKey("0", "", 1.5f, colors, alpha))
        btm.addView(makeCharKey("=", "", 0.9f, colors, alpha))
        btm.addView(makeCharKey(".", "", 0.9f, colors, alpha))
        btm.addView(makeSpecialKey("⏎", 1.2f, colors, alpha, true) { sendEnter() })
        mainPanel.addView(btm)
    }

    private fun buildAglcLayout(colors: IntArray, alpha: Int) {
        val r1 = listOf(
            "ə" to "əə", "ɛ" to "ɛɛ", "ø" to "øø", "ɔ" to "ɔɔ", "ɤ" to "ɤɤ",
            "ɨ" to "ɨɨ", "ʉ" to "ʉʉ", "ɑ" to "ɑɑ", "æ" to "œ", "ʔ" to "'"
        )
        val r2 = listOf(
            "ɓ" to "Ƃ", "ɗ" to "Ɗ", "ŋ" to "Ŋ", "ɲ" to "Ɲ", "ɣ" to "Ɣ",
            "ƴ" to "Ƴ", "ʃ" to "Ʃ", "ʒ" to "Ʒ", "ʋ" to "Ʋ", "ɽ" to "Ɽ"
        )
        val r3 = listOf(
            "ø̧" to "ǿ̧", "ɤ̧" to "ɤ̧́", "ə̧" to "ə̧́", "ɔ̧" to "ɔ̧́", "ɛ̧" to "ɛ̧́",
            "ɨ̧" to "ɨ̧́", "ʉ̧" to "ʉ̧́", "ɑ̧" to "ɑ̧́"
        )
        mainPanel.addView(buildKeyRow(r1, colors, alpha))
        mainPanel.addView(buildKeyRow(r2, colors, alpha))

        val r3View = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val shiftLabel = when (shiftState) { 2 -> "⇪"; 1 -> "⬆"; else -> "⇧" }
        r3View.addView(makeSpecialKey(shiftLabel, 1.3f, colors, alpha, shiftState > 0) {
            shiftState = (shiftState + 1) % 3
            rebuildKeyboard()
        })
        for ((ch, sub) in r3) {
            val disp = if (shiftState > 0) ch.uppercase() else ch
            r3View.addView(makeCharKey(disp, sub, 1f, colors, alpha))
        }
        r3View.addView(makeBackspaceKey(1.3f, colors, alpha))
        mainPanel.addView(r3View)

        mainPanel.addView(buildBottomRow(colors, alpha))
    }
    
    private fun buildToolsPanel(colors: IntArray, alpha: Int) {
        val grid = listOf(
            listOf("😊 Emojis" to "EMOJI", "📋 Presse-papier" to "CLIP", "🔊 Lire texte" to "TTS"),
            listOf("<I> Édition" to "EDIT", "✋ Une main" to "ONEHAND", "🕵️ Privé ${if (incognito) "ON" else "OFF"}" to "INCOG"),
            listOf("📏 Taille" to "HEIGHT", "🎨 Thème/Photo" to "SETTINGS", "🌐 Clavier" to "LANG")
        )
        for (row in grid) {
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; weightSum = 3f }
            for ((lbl, act) in row) {
                val btn = TextView(this).apply {
                    text = lbl
                    textSize = 13f
                    gravity = Gravity.CENTER
                    setTextColor(colors[4])
                    background = makeRoundedBg(colors[1], alpha, 18f)
                    setPadding(8, 28, 8, 28)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        setMargins(6, 6, 6, 6)
                    }
                    setOnClickListener {
                        feedback()
                        when (act) {
                            "EMOJI" -> { mode = "EMOJI"; rebuildKeyboard() }
                            "CLIP" -> { mode = "CLIP"; rebuildKeyboard() }
                            "EDIT" -> { mode = "EDIT"; rebuildKeyboard() }
                            "TTS" -> speakCurrentText()
                            "ONEHAND" -> { oneHandMode = (oneHandMode + 1) % 3; rebuildKeyboard() }
                            "INCOG" -> { incognito = !incognito; rebuildKeyboard() }
                            "HEIGHT" -> { heightScale = if (heightScale > 1.1f) 0.9f else heightScale + 0.12f; rebuildKeyboard() }
                            "SETTINGS" -> {
                                val i = Intent(this@AglcKeyboardService, MainActivity::class.java).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                startActivity(i)
                            }
                            "LANG" -> {
                                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                                imm.showInputMethodPicker()
                            }
                        }
                    }
                }
                line.addView(btn)
            }
            mainPanel.addView(line)
        }
        mainPanel.addView(makeSpecialKey("← Retour au clavier", 1f, colors, alpha, true) {
            mode = "ALPHA"; rebuildKeyboard()
        })
    }

    private fun buildEmojiPanel(colors: IntArray, alpha: Int) {
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 310)
        }
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        if (emojiTab == "KAOMOJI") {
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
                        text = k
                        textSize = 14f
                        gravity = Gravity.CENTER
                        setTextColor(colors[4])
                        background = makeRoundedBg(colors[1], alpha, 12f)
                        setPadding(4, 18, 4, 18)
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                            setMargins(4, 4, 4, 4)
                        }
                        setOnClickListener { feedback(); commitChar(k) }
                    })
                }
                content.addView(line)
            }
        } else if (emojiTab == "GIF") {
            content.addView(TextView(this).apply {
                text = "Les GIFs animés utilisent les serveurs Google.\nAppuie ci-dessous pour basculer sur Gboard envoyer ton GIF !"
                textSize = 13f
                gravity = Gravity.CENTER
                setTextColor(colors[4])
                setPadding(24, 30, 24, 20)
            })
            content.addView(makeSpecialKey("🌐 Ouvrir Gboard pour GIFs", 1f, colors, alpha, true) {
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                imm.showInputMethodPicker()
            })
        } else {
            val emojis = listOf(
                listOf("😀", "😂", "🤣", "😊", "😍", "🥰", "😎", "🤩", "🤔", "😅"),
                listOf("😭", "😤", "😡", "🤯", "🥳", "😴", "🥺", "🙄", "😬", "🤫"),
                listOf("🙏", "👏", "💪", "👍", "👎", "✌️", "🤝", "🫶", "🔥", "💯"),
                listOf("❤️", "💛", "💚", "💙", "🖤", "🇨🇲", "✨", "🎉", "🎶", "⚽"),
                listOf("🍍", "🍔", "🍕", "☕", "📚", "💻", "📱", "🚀", "👑", "💎")
            )
            for (row in emojis) {
                val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; weightSum = 10f }
                for (em in row) {
                    line.addView(TextView(this).apply {
                        text = em
                        textSize = 21f
                        gravity = Gravity.CENTER
                        setPadding(2, 12, 2, 12)
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        setOnClickListener { feedback(); commitChar(em) }
                    })
                }
                content.addView(line)
            }
        }

        scroll.addView(content)
        mainPanel.addView(scroll)

        val btm = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btm.addView(makeSpecialKey("ABC", 1.2f, colors, alpha, false) { mode = "ALPHA"; rebuildKeyboard() })
        btm.addView(makeSpecialKey("😊", 1f, colors, alpha, emojiTab == "EMOJI") { emojiTab = "EMOJI"; rebuildKeyboard() })
        btm.addView(makeSpecialKey("GIF", 1f, colors, alpha, emojiTab == "GIF") { emojiTab = "GIF"; rebuildKeyboard() })
        btm.addView(makeSpecialKey(":-)", 1f, colors, alpha, emojiTab == "KAOMOJI") { emojiTab = "KAOMOJI"; rebuildKeyboard() })
        btm.addView(makeBackspaceKey(1.2f, colors, alpha))
        mainPanel.addView(btm)
    }

    private fun buildClipboardPanel(colors: IntArray, alpha: Int) {
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 320)
        }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        if (clipHistory.isEmpty()) {
            list.addView(TextView(this).apply {
                text = "Presse-papiers vide. Copie un texte pour le voir ici !"
                setTextColor(colors[4])
                setPadding(20, 40, 20, 40)
            })
        } else {
            for (item in clipHistory) {
                list.addView(TextView(this).apply {
                    text = item
                    maxLines = 2
                    setTextColor(colors[4])
                    background = makeRoundedBg(colors[1], alpha, 14f)
                    setPadding(20, 16, 20, 16)
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        setMargins(6, 6, 6, 6)
                    }
                    setOnClickListener { feedback(); commitChar(item) }
                })
            }
        }
        scroll.addView(list)
        mainPanel.addView(scroll)
        mainPanel.addView(makeSpecialKey("← Retour au clavier", 1f, colors, alpha, true) { mode = "ALPHA"; rebuildKeyboard() })
    }

    private fun buildTextEditPanel(colors: IntArray, alpha: Int) {
        val r1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; weightSum = 3f }
        r1.addView(makeSpecialKey("Tout sélect.", 1f, colors, alpha, false) {
            currentInputConnection?.performContextMenuAction(android.R.id.selectAll)
        })
        r1.addView(makeSpecialKey("↑ Haut", 1f, colors, alpha, false) { sendDownUpKeyEvents(android.view.KeyEvent.KEYCODE_DPAD_UP) })
        r1.addView(makeSpecialKey("Copier", 1f, colors, alpha, false) {
            currentInputConnection?.performContextMenuAction(android.R.id.copy)
        })

        val r2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; weightSum = 3f }
        r2.addView(makeSpecialKey("← Gauche", 1f, colors, alpha, false) { sendDownUpKeyEvents(android.view.KeyEvent.KEYCODE_DPAD_LEFT) })
        r2.addView(makeSpecialKey("↓ Bas", 1f, colors, alpha, false) { sendDownUpKeyEvents(android.view.KeyEvent.KEYCODE_DPAD_DOWN) })
        r2.addView(makeSpecialKey("Droite →", 1f, colors, alpha, false) { sendDownUpKeyEvents(android.view.KeyEvent.KEYCODE_DPAD_RIGHT) })

        val r3 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; weightSum = 3f }
        r3.addView(makeSpecialKey("Couper", 1f, colors, alpha, false) {
            currentInputConnection?.performContextMenuAction(android.R.id.cut)
        })
        r3.addView(makeSpecialKey("Coller", 1f, colors, alpha, false) {
            currentInputConnection?.performContextMenuAction(android.R.id.paste)
        })
        r3.addView(makeSpecialKey("ABC", 1f, colors, alpha, true) { mode = "ALPHA"; rebuildKeyboard() })

        mainPanel.addView(r1)
        mainPanel.addView(r2)
        mainPanel.addView(r3)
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
            row.addView(makeSpecialKey("ABC", 1.3f, colors, alpha, false) { mode = "ALPHA"; rebuildKeyboard() })
            row.addView(makeSpecialKey("1234", 1.2f, colors, alpha, false) { mode = "NUMPAD"; rebuildKeyboard() })
        } else {
            row.addView(makeSpecialKey("?123", 1.3f, colors, alpha, false) { mode = "NUM"; rebuildKeyboard() })
            row.addView(makeSpecialKey("AGLC", 1.3f, colors, alpha, mode == "AGLC") {
                mode = if (mode == "AGLC") "ALPHA" else "AGLC"
                rebuildKeyboard()
            })
        }
        row.addView(makeCharKey(",", "", 0.85f, colors, alpha))
        row.addView(makeSpecialKey("😊", 0.9f, colors, alpha, false) { mode = "EMOJI"; rebuildKeyboard() })
        row.addView(makeSpaceKey(3.2f, colors, alpha))
        row.addView(makeCharKey(".", "", 0.85f, colors, alpha))
        row.addView(makeSpecialKey("⏎", 1.3f, colors, alpha, true) { sendEnter() })
        return row
    }

    private fun makeCharKey(label: String, subLabel: String, weight: Float, colors: IntArray, alpha: Int): View {
        val frame = FrameLayout(this).apply {
            background = makeRoundedBg(colors[1], alpha, 14f)
            layoutParams = LinearLayout.LayoutParams(0, (124 * heightScale).toInt(), weight).apply {
                setMargins(3, 4, 3, 4)
            }
        }
        val mainTv = TextView(this).apply {
            text = label
            textSize = if (label.length > 1) 15f else 19f
            setTextColor(colors[4])
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        frame.addView(mainTv)

        if (subLabel.isNotEmpty()) {
            val subTv = TextView(this).apply {
                text = subLabel
                textSize = 9.5f
                setTextColor(Color.parseColor("#9AA0A6"))
                gravity = Gravity.TOP or Gravity.END
                setPadding(0, 3, 6, 0)
                layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            }
            frame.addView(subTv)
        }

        frame.setOnClickListener {
            feedback()
            commitChar(label)
        }
        if (subLabel.isNotEmpty()) {
            frame.setOnLongClickListener {
                feedback()
                commitChar(subLabel)
                true
            }
        }
        return frame
    }
        private fun makeSpecialKey(label: String, weight: Float, colors: IntArray, alpha: Int, accent: Boolean, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            textSize = if (label.length > 2) 13f else 17f
            setTypeface(null, Typeface.BOLD)
            setTextColor(colors[4])
            gravity = Gravity.CENTER
            background = makeRoundedBg(if (accent) colors[3] else colors[2], alpha, 14f)
            layoutParams = LinearLayout.LayoutParams(0, (124 * heightScale).toInt(), weight).apply {
                setMargins(3, 4, 3, 4)
            }
            setOnClickListener {
                feedback()
                onClick()
            }
        }
    }

    private fun makeIconChip(label: String, colors: IntArray, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            textSize = 18f
            setTextColor(colors[4])
            gravity = Gravity.CENTER
            setPadding(20, 10, 20, 10)
            setOnClickListener {
                feedback()
                onClick()
            }
        }
    }

    private fun makeOneHandSideBar(colors: IntArray, isLeft: Boolean): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(8, 8, 8, 8)
            addView(makeIconChip("⛶", colors) { oneHandMode = 0; rebuildKeyboard() })
            addView(makeIconChip(if (isLeft) "→" else "←", colors) {
                oneHandMode = if (isLeft) 2 else 1
                rebuildKeyboard()
            })
        }
    }

    private fun makeSpaceKey(weight: Float, colors: IntArray, alpha: Int): TextView {
        var downX = 0f
        var moved = false
        var lastSpaceTime = 0L
        return TextView(this).apply {
            text = "AGLC • FR/EN"
            textSize = 12f
            setTextColor(Color.parseColor("#9AA0A6"))
            gravity = Gravity.CENTER
            background = makeRoundedBg(colors[1], alpha, 14f)
            layoutParams = LinearLayout.LayoutParams(0, (124 * heightScale).toInt(), weight).apply {
                setMargins(3, 4, 3, 4)
            }
            setOnTouchListener { _, ev ->
                when (ev.action) {
                    MotionEvent.ACTION_DOWN -> { downX = ev.x; moved = false; true }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = ev.x - downX
                        if (kotlin.math.abs(dx) > 28f) {
                            moved = true
                            downX = ev.x
                            feedback()
                            val code = if (dx > 0) android.view.KeyEvent.KEYCODE_DPAD_RIGHT else android.view.KeyEvent.KEYCODE_DPAD_LEFT
                            sendDownUpKeyEvents(code)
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
                                currentInputConnection?.commitText(" ", 1)
                            }
                            lastSpaceTime = now
                            rebuildKeyboard()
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
            text = "⌫"
            textSize = 18f
            setTextColor(colors[4])
            gravity = Gravity.CENTER
            background = makeRoundedBg(colors[2], alpha, 14f)
            layoutParams = LinearLayout.LayoutParams(0, (124 * heightScale).toInt(), weight).apply {
                setMargins(3, 4, 3, 4)
            }
            setOnTouchListener { _, ev ->
                when (ev.action) {
                    MotionEvent.ACTION_DOWN -> {
                        feedback()
                        deleteOneChar()
                        deleteRunnable = object : Runnable {
                            override fun run() {
                                deleteOneChar()
                                handler.postDelayed(this, 65)
                            }
                        }
                        handler.postDelayed(deleteRunnable!!, 380)
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        deleteRunnable?.let { handler.removeCallbacks(it) }
                        rebuildKeyboard()
                        true
                    }
                    else -> false
                }
            }
        }
    }

    private fun deleteOneChar() {
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(2, 0)?.toString() ?: ""
        if (before.isNotEmpty()) {
            ic.deleteSurroundingText(1, 0)
        }
    }

    private fun commitChar(ch: String) {
        val ic = currentInputConnection ?: return
        ic.commitText(ch, 1)
        if (shiftState == 1) shiftState = 0
        rebuildKeyboard()
    }

    private fun applyCombining(comb: String) {
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(1, 0)?.toString() ?: ""
        if (before.isNotEmpty()) {
            ic.commitText(comb, 1)
        }
    }

    private fun stripLastDiacritic() {
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(1, 0)?.toString() ?: ""
        if (before.isNotEmpty()) {
            val ch = before[0]
            if (Character.getType(ch) == Character.NON_SPACING_MARK.toInt()) {
                ic.deleteSurroundingText(1, 0)
            }
        }
    }

    private fun sendEnter() {
        val ic = currentInputConnection ?: return
        ic.sendKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_ENTER))
        ic.sendKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_ENTER))
    }

    private fun getCurrentWordPrefix(): String {
        val before = currentInputConnection?.getTextBeforeCursor(30, 0)?.toString() ?: return ""
        val idx = before.indexOfLast { it.isWhitespace() }
        return if (idx == -1) before else before.substring(idx + 1)
    }

    private fun computeSuggestions(): List<String> {
        val prefix = getCurrentWordPrefix()
        if (prefix.isEmpty()) return listOf("Bonjour", "C'est", "Mbə̀lì")
        val low = prefix.lowercase()
        val shortcuts = mutableMapOf<String, String>()
        val raw = prefs.getString("custom_shortcuts", "aglc=Alphabet Général des Langues Camerounaises|mb=Mbə̀lì") ?: ""
        for (entry in raw.split("|")) {
            val p = entry.split("=", limit = 2)
            if (p.size == 2 && p[0].isNotBlank()) shortcuts[p[0]] = p[1]
        }
        val res = mutableListOf<String>()
        shortcuts[low]?.let { res.add(it) }
        for (w in commonWords) {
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
        rebuildKeyboard()
    }

    private fun speakCurrentText() {
        if (!ttsReady) return
        val text = currentInputConnection?.getTextBeforeCursor(300, 0)?.toString() ?: ""
        if (text.isNotBlank()) {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "aglc_tts")
        }
    }

    private fun toggleVoiceInput() {
        if (isListening) {
            speechRecognizer?.stopListening()
            isListening = false
            rebuildKeyboard()
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            Toast.makeText(this, "Reconnaissance vocale indisponible", Toast.LENGTH_SHORT).show()
            return
        }
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(p: Bundle?) { isListening = true; rebuildKeyboard() }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(r: Float) {}
                override fun onBufferReceived(b: ByteArray?) {}
                override fun onEndOfSpeech() { isListening = false; rebuildKeyboard() }
                override fun onError(e: Int) { isListening = false; rebuildKeyboard() }
                override fun onResults(results: Bundle?) {
                    isListening = false
                    val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (!spoken.isNullOrBlank()) currentInputConnection?.commitText("$spoken ", 1)
                           rebuildKeyboard()
                }
                override fun onPartialResults(p: Bundle?) {}
                override fun onEvent(t: Int, p: Bundle?) {}
            })
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "fr-FR")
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

