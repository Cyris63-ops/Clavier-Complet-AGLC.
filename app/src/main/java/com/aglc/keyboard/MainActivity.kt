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
        
