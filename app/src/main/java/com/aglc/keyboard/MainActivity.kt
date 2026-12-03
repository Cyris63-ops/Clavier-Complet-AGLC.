package com.aglc.keyboard

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(48, 80, 48, 48)
        }

        val title = TextView(this).apply {
            text = "Clavier AGLC Complet"
            textSize = 24f
            setPadding(0, 0, 0, 32)
        }

        val btnEnable = Button(this).apply {
            text = "1. Activer le clavier dans les paramètres"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
            }
        }

        val btnSelect = Button(this).apply {
            text = "2. Choisir le Clavier AGLC"
            setOnClickListener {
                val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
                imm.showInputMethodPicker()
            }
        }

        val testBox = EditText(this).apply {
            hint = "3. Teste ton clavier AGLC ici (ex: ǿ̧, ɤ, ə, ɓ, ŋ)..."
            minLines = 3
        }

        layout.addView(title)
        layout.addView(btnEnable)
        layout.addView(btnSelect)
        layout.addView(testBox)
        setContentView(layout)
    }
}
