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
    
