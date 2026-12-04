package com.aglc.keyboard

import android.Manifest
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat

class MainActivity : AppCompatActivity() {

    private val prefs by lazy { getSharedPreferences("aglc_prefs", Context.MODE_PRIVATE) }
    private lateinit var statusWallpaper: TextView
    private lateinit var shortcutsContainer: LinearLayout

    private val pickImageLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) {}
            prefs.edit().putString("wallpaper_uri", uri.toString()).apply()
            statusWallpaper.text = "Fond photo : Actif ✅"
            Toast.makeText(this, "Fond d'écran enregistré !", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        ActivityCompat.requestPermissions(
            this,
            arrayOf(Manifest.permission.RECORD_AUDIO),
            101
        )

        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#121318"))
            isFillViewport = true
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(44, 60, 44, 80)
        }

        val title = TextView(this).apply {
            text = "Clavier AGLC Pro v2.0"
            textSize = 24f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(0, 0, 0, 8)
        }

        val subtitle = TextView(this).apply {
            text = "Clavier complet français, anglais & langues camerounaises"
            textSize = 13f
            setTextColor(Color.parseColor("#9AA0A6"))
            setPadding(0, 0, 0, 32)
        }

        root.addView(title)
        root.addView(subtitle)

        // Section 1 : Activation
        root.addView(makeSectionTitle("1. Activation rapide"))
        root.addView(makeButton("Activer dans les paramètres Android", "#007A5E") {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        })
        root.addView(makeButton("Choisir Clavier AGLC Cameroun", "#2A2E39") {
            val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showInputMethodPicker()
        })

        // Section 2 : Thèmes & Fond d'écran
        root.addView(makeSectionTitle("2. Thèmes & Fond d'écran"))
        val themeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            weightSum = 4f
            setPadding(0, 0, 0, 16)
        }
        val themes = listOf(
            "Sombre" to "dark",
            "Gboard" to "gboard",
            "Cameroun" to "cameroon",
            "Clair" to "light"
        )
        for ((label, key) in themes) {
            val btn = Button(this).apply {
                text = label
                textSize = 12f
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.parseColor("#2A2E39"))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(6, 0, 6, 0)
                }
                setOnClickListener {
                    prefs.edit().putString("theme", key).apply()
                    Toast.makeText(this@MainActivity, "Thème $label appliqué !", Toast.LENGTH_SHORT).show()
                }
            }
            themeRow.addView(btn)
        }
        root.addView(themeRow)

        statusWallpaper = TextView(this).apply {
            val hasWall = !prefs.getString("wallpaper_uri", null).isNullOrEmpty()
            text = if (hasWall) "Fond photo : Actif ✅" else "Fond photo : Aucun (couleur unie)"
            textSize = 13f
            setTextColor(Color.parseColor("#BDC1C6"))
            setPadding(0, 4, 0, 12)
        }
        root.addView(statusWallpaper)

        val wallBtnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            weightSum = 2f
        }
        wallBtnRow.addView(Button(this).apply {
            text = "Choisir une photo"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#1E6091"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(0, 0, 8, 12)
            }
            setOnClickListener {
                pickImageLauncher.launch(arrayOf("image/*"))
            }
        })
        wallBtnRow.addView(Button(this).apply {
            text = "Retirer la photo"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#5C2B29"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(8, 0, 0, 12)
            }
            setOnClickListener {
                prefs.edit().remove("wallpaper_uri").apply()
                statusWallpaper.text = "Fond photo : Aucun (couleur unie)"
                Toast.makeText(this@MainActivity, "Photo retirée", Toast.LENGTH_SHORT).show()
            }
        })
        root.addView(wallBtnRow)

        val alphaLabel = TextView(this).apply {
            text = "Opacité des touches sur photo (${prefs.getInt("key_alpha", 215)}/255)"
            textSize = 13f
            setTextColor(Color.parseColor("#BDC1C6"))
        }
        val alphaSeek = SeekBar(this).apply {
            max = 255
            progress = prefs.getInt("key_alpha", 215)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, f: Boolean) {
                    val v = p.coerceAtLeast(60)
                    alphaLabel.text = "Opacité des touches sur photo ($v/255)"
                    prefs.edit().putInt("key_alpha", v).apply()
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        root.addView(alphaLabel)
        root.addView(alphaSeek)

        // Section 3 : Sensations de frappe
        root.addView(makeSectionTitle("3. Vibration & Son de frappe"))
        val vibSwitch = Switch(this).apply {
            text = "Vibration au toucher (Haptique)"
            isChecked = prefs.getBoolean("haptic_enabled", true)
            setTextColor(Color.WHITE)
            setPadding(0, 12, 0, 12)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean("haptic_enabled", checked).apply()
            }
        }
        val vibStrengthLabel = TextView(this).apply {
            text = "Force de la vibration : ${prefs.getInt("haptic_ms", 18)} ms"
            textSize = 13f
            setTextColor(Color.parseColor("#BDC1C6"))
        }
        val vibSeek = SeekBar(this).apply {
            max = 50
            progress = prefs.getInt("haptic_ms", 18)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, f: Boolean) {
                    val ms = p.coerceAtLeast(5)
                    vibStrengthLabel.text = "Force de la vibration : $ms ms"
                    prefs.edit().putInt("haptic_ms", ms).apply()
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        val soundSwitch = Switch(this).apply {
            text = "Son des touches (Clic)"
            isChecked = prefs.getBoolean("sound_enabled", false)
            setTextColor(Color.WHITE)
            setPadding(0, 16, 0, 16)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean("sound_enabled", checked).apply()
            }
        }
        root.addView(vibSwitch)
        root.addView(vibStrengthLabel)
        root.addView(vibSeek)
        root.addView(soundSwitch)

        // Section 4 : Dictionnaire personnel / Abréviations
        root.addView(makeSectionTitle("4. Mes raccourcis de texte"))
        val trigInput = EditText(this).apply {
            hint = "Raccourci (ex: mb)"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
        }
        val expInput = EditText(this).apply {
            hint = "Texte complet (ex: Mbə̀lì)"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
        }
        root.addView(trigInput)
        root.addView(expInput)
        root.addView(makeButton("Ajouter ce raccourci", "#007A5E") {
            val k = trigInput.text.toString().trim().lowercase()
            val v = expInput.text.toString().trim()
            if (k.isNotEmpty() && v.isNotEmpty()) {
                val map = loadShortcuts().toMutableMap()
                map[k] = v
                saveShortcuts(map)
                trigInput.setText("")
                expInput.setText("")
                refreshShortcutsUI()
            }
        })
        shortcutsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        root.addView(shortcutsContainer)
        refreshShortcutsUI()
        // Presse-papiers & Serveurs en ligne (GIF / Stickers)
        root.addView(makeSectionTitle("Presse-papiers & API GIF/Stickers"))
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
        root.addView(expireLabel)
        root.addView(expireSeek)
        root.addView(giphyInput)
        root.addView(makeButton("Enregistrer la clé Giphy", "#007A5E") {
            prefs.edit().putString("giphy_api_key", giphyInput.text.toString().trim()).apply()
            Toast.makeText(this@MainActivity, "Clé Giphy enregistrée !", Toast.LENGTH_SHORT).show()
        })
        
        // Section 5 : Zone de test
                val testBox = EditText(this).apply {
            hint = "Tape ici pour tester (ex: c'est ǿ̧, ɤ, ə, ɓ, ŋ)..."
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            textSize = 18f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 3
            gravity = Gravity.TOP or Gravity.START
            setBackgroundColor(Color.parseColor("#1E2028"))
            setPadding(24, 24, 24, 24)
        }
        root.addView(testBox)

        scroll.addView(root)
        setContentView(scroll)
    }

    private fun makeSectionTitle(label: String): TextView = TextView(this).apply {
        text = label
        textSize = 16f
        setTypeface(null, Typeface.BOLD)
        setTextColor(Color.parseColor("#FCD116"))
        setPadding(0, 36, 0, 12)
    }

    private fun makeButton(label: String, bgHex: String, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        setTextColor(Color.WHITE)
        setBackgroundColor(Color.parseColor(bgHex))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, 0, 0, 14) }
        setOnClickListener { onClick() }
    }

    private fun loadShortcuts(): Map<String, String> {
        val raw = prefs.getString("custom_shortcuts", "aglc=Alphabet Général des Langues Camerounaises|mb=Mbə̀lì") ?: ""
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

