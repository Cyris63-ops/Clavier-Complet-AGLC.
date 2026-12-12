package com.aglc.keyboard

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private val prefs by lazy { getSharedPreferences("aglc_prefs", Context.MODE_PRIVATE) }
    private lateinit var shortcutsContainer: LinearLayout

    private val pickWallpaper = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) {}
            prefs.edit().putString("wallpaper_uri", uri.toString()).apply()
            Toast.makeText(this, "Fond d'écran enregistré !", Toast.LENGTH_SHORT).show()
        }
    }

    private val requestMediaPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val msg = if (granted) "Accès aux captures d'écran activé !" else "Permission refusée"
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }
    
    private val requestAudioPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
    val msg = if (granted) "Microphone activé pour la dictée vocale !" else "Permission micro refusée"
    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0F1115"))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 48, 36, 80)
        }

        val title = TextView(this).apply {
            text = "Clavier AGLC Pro v2.2"
            textSize = 26f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
        }
        val subtitle = TextView(this).apply {
            text = "Langues Camerounaises • Français • Anglais • Traduction Directe"
            textSize = 13f
            setTextColor(Color.parseColor("#9AA0A6"))
            setPadding(0, 6, 0, 32)
        }
        root.addView(title)
        root.addView(subtitle)

        // Carte 1 : Activation
        val c1 = makeCard()
        c1.addView(makeSectionTitle("1. Activation rapide"))
        c1.addView(makeButton("Activer dans les paramètres Android", "#007A5E") {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        })
        c1.addView(makeButton("Choisir Clavier AGLC Cameroun", "#1E88E5") {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showInputMethodPicker()
        })
        c1.addView(makeButton("Autoriser les captures dans le presse-papiers", "#2E3038") {
            val perm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                Manifest.permission.READ_MEDIA_IMAGES
            } else { 
                        
                Manifest.permission.READ_EXTERNAL_STORAGE
            }
            if (ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, "Déjà autorisé !", Toast.LENGTH_SHORT).show()
            } else {
                requestMediaPerm.launch(perm)
            }
        })
        c1.addView(makeButton("Autoriser le microphone (Dictée vocale)", "#2E3038") {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, "Microphone déjà autorisé !", Toast.LENGTH_SHORT).show()
            } else {
                requestAudioPerm.launch(Manifest.permission.RECORD_AUDIO)
            }
        })
        root.addView(c1)

        // Carte 2 : Thèmes & Fond d'écran
        val c2 = makeCard()
        c2.addView(makeSectionTitle("2. Thèmes & Fond d'écran photo"))
        val themeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            weightSum = 4f
        }
        val themes = listOf("Gboard" to "gboard", "Sombre" to "dark", "Cameroun" to "cameroon", "Clair" to "light")
        for ((label, code) in themes) {
            val btn = Button(this).apply {
                text = label
                textSize = 11f
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.parseColor("#2A2D37"))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(4, 0, 4, 16)
                }
                setOnClickListener {
                    prefs.edit().putString("theme", code).apply()
                    Toast.makeText(this@MainActivity, "Thème : $label", Toast.LENGTH_SHORT).show()
                }
            }
            themeRow.addView(btn)
        }
        c2.addView(themeRow)

        c2.addView(makeButton("Choisir une photo de fond d'écran", "#3949AB") {
            pickWallpaper.launch(arrayOf("image/*"))
        })
        c2.addView(makeButton("Retirer la photo de fond", "#424242") {
            prefs.edit().remove("wallpaper_uri").apply()
            Toast.makeText(this, "Fond photo retiré", Toast.LENGTH_SHORT).show()
        })

        val alphaLabel = TextView(this).apply {
            text = "Opacité des touches sur photo : ${prefs.getInt("key_alpha", 215)}"
            textSize = 13f
            setTextColor(Color.parseColor("#BDC1C6"))
            setPadding(0, 12, 0, 4)
        }
        val alphaSeek = SeekBar(this).apply {
            max = 255
            progress = prefs.getInt("key_alpha", 215)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    val v = p.coerceAtLeast(80)
                    alphaLabel.text = "Opacité des touches sur photo : $v"
                    prefs.edit().putInt("key_alpha", v).apply()
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        c2.addView(alphaLabel)
        c2.addView(alphaSeek)
        root.addView(c2)
                // Carte 3 : Vibration, Son & Taille
        val c3 = makeCard()
        c3.addView(makeSectionTitle("3. Sensations & Taille"))
        val hapticSwitch = Switch(this).apply {
            text = "Vibration au toucher (Haptique)"
            setTextColor(Color.WHITE)
            isChecked = prefs.getBoolean("haptic_enabled", true)
            setOnCheckedChangeListener { _, checked -> prefs.edit().putBoolean("haptic_enabled", checked).apply() }
        }
        val hapticLabel = TextView(this).apply {
            text = "Intensité vibration : ${prefs.getInt("haptic_ms", 16)} ms"
            textSize = 13f
            setTextColor(Color.parseColor("#BDC1C6"))
        }
        val hapticSeek = SeekBar(this).apply {
            max = 50
            progress = prefs.getInt("haptic_ms", 16)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, f: Boolean) {
                    hapticLabel.text = "Intensité vibration : $p ms"
                    prefs.edit().putInt("haptic_ms", p).apply()
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        val soundSwitch = Switch(this).apply {
            text = "Son de clic des touches"
            setTextColor(Color.WHITE)
            isChecked = prefs.getBoolean("sound_enabled", false)
            setOnCheckedChangeListener { _, checked -> prefs.edit().putBoolean("sound_enabled", checked).apply() }
        }
        c3.addView(hapticSwitch)
        c3.addView(hapticLabel)
        c3.addView(hapticSeek)
        c3.addView(soundSwitch)
        root.addView(c3)

        // Carte 4 : Presse-papiers & API GIF/Stickers
        val c4 = makeCard()
        c4.addView(makeSectionTitle("4. Presse-papiers & API GIF/Stickers"))
        val expireLabel = TextView(this).apply {
            val cur = prefs.getInt("clip_expire_min", 10)
            text = if (cur == 0) "Suppression auto non-épinglés : Jamais" else "Suppression auto non-épinglés : après $cur min"
            textSize = 13f
            setTextColor(Color.parseColor("#BDC1C6"))
        }
        val expireSeek = SeekBar(this).apply {
            max = 60
            progress = prefs.getInt("clip_expire_min", 10)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, f: Boolean) {
                    expireLabel.text = if (p == 0) "Suppression auto non-épinglés : Jamais" else "Suppression auto non-épinglés : après $p min"
                    prefs.edit().putInt("clip_expire_min", p).apply()
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        val giphyInput = EditText(this).apply {
            hint = "Clé API Giphy gratuite (https://giphy.com)"
            setText(prefs.getString("giphy_api_key", ""))
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
        }
        c4.addView(expireLabel)
        c4.addView(expireSeek)
        c4.addView(giphyInput)
        c4.addView(makeButton("Enregistrer la clé Giphy", "#007A5E") {
            prefs.edit().putString("giphy_api_key", giphyInput.text.toString().trim()).apply()
            Toast.makeText(this@MainActivity, "Clé Giphy enregistrée !", Toast.LENGTH_SHORT).show()
        })
        root.addView(c4)

        // Carte 5 : Raccourcis & Zone de test
        val c5 = makeCard()
        c5.addView(makeSectionTitle("5. Raccourcis & Zone de test"))
        val keyInput = EditText(this).apply { hint = "Abréviation (ex: ol)"; setTextColor(Color.WHITE); setHintTextColor(Color.GRAY) }
        val valInput = EditText(this).apply { hint = "Texte complet (ex: Óliá'á)"; setTextColor(Color.WHITE); setHintTextColor(Color.GRAY) }
        shortcutsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        refreshShortcutsUI()
        c5.addView(keyInput)
        c5.addView(valInput)
        c5.addView(makeButton("Ajouter le raccourci", "#007A5E") {
            val k = keyInput.text.toString().trim().lowercase()
            val v = valInput.text.toString().trim()
            if (k.isNotEmpty() && v.isNotEmpty()) {
                val map = loadShortcuts().toMutableMap()
                map[k] = v
                saveShortcuts(map)
                keyInput.setText("")
                valInput.setText("")
                refreshShortcutsUI()
            }
        })
        c5.addView(shortcutsContainer)

        val testBox = EditText(this).apply {
            hint = "Tape ici pour tester (Óliá'á, ǿ̧, ɤ, ə, ɓ, ŋ)..."
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            textSize = 18f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 3
            gravity = Gravity.TOP or Gravity.START
            setBackgroundColor(Color.parseColor("#14161D"))
            setPadding(24, 24, 24, 24)
        }
        c5.addView(testBox)
        root.addView(c5)

        scroll.addView(root)
        setContentView(scroll)
    }

    private fun makeCard(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#181A20"))
            cornerRadius = 28f
        }
        setPadding(28, 24, 28, 28)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, 0, 0, 24) }
    }

    private fun makeSectionTitle(label: String): TextView = TextView(this).apply {
        text = label
        textSize = 16f
        setTypeface(null, Typeface.BOLD)
        setTextColor(Color.parseColor("#FCD116"))
        setPadding(0, 0, 0, 14)
    }

    private fun makeButton(label: String, bgHex: String, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        setTextColor(Color.WHITE)
        background = GradientDrawable().apply {
            setColor(Color.parseColor(bgHex))
            cornerRadius = 20f
        }
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, 0, 0, 14) }
        setOnClickListener { onClick() }
    }

    private fun loadShortcuts(): Map<String, String> {
        val raw = prefs.getString("custom_shortcuts", "aglc=Alphabet Général des Langues Camerounaises|ol=Óliá'á") ?: ""
        return raw.split("|").mapNotNull {
            val parts = it.split("=", limit = 2)
            if (parts.size == 2 && parts[0].isNotBlank()) parts[0] to parts[1] else null
        }.toMap()
    }

    private fun saveShortcuts(map: Map<String, String>) {
        val encoded = map.entries.joinToString("|") { "${it.key}=${it.value}" }
        prefs.edit().putString("custom_shortcuts", encoded).apply()
    }

    private fun refreshShortcutsUI() {
        shortcutsContainer.removeAllViews()
        for ((k, v) in loadShortcuts()) {
            val row = TextView(this).apply {
                text = "• $k  →  $v   (appuie pour supprimer)"
                textSize = 13f
                setTextColor(Color.parseColor("#BDC1C6"))
                setPadding(0, 6, 0, 6)
                setOnClickListener {
                    val m = loadShortcuts().toMutableMap()
                    m.remove(k)
                    saveShortcuts(m)
                    refreshShortcutsUI()
                }
            }
            shortcutsContainer.addView(row)
        }
    }
}

