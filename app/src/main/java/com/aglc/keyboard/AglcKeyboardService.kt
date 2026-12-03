package com.aglc.keyboard

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import java.text.Normalizer

class AglcKeyboardService : InputMethodService() {

    private var isShift = false
    private var isSymbols = false
    private lateinit var rootLayout: LinearLayout

    // Barre supérieure : Cédille AGLC, Tilde, et Tons combinants
    private val diacritics = listOf(
        "◌̧" to "\u0327", // Cédille nasale AGLC
        "◌̃" to "\u0303", // Tilde nasal
        "◌́" to "\u0301", // Ton haut (aigu)
        "◌̀" to "\u0300", // Ton bas (grave)
        "◌̂" to "\u0302", // Ton descendant
        "◌̌" to "\u030C", // Ton montant (caron)
        "◌̄" to "\u0304", // Ton moyen (macron)
        "ʔ" to "ʔ"       // Coup de glotte rapide
    )

    // Appuis longs complets AGLC (Voyelles + Cédille + Tilde + Consonnes)
    private val longPressMap = mapOf(
        "a" to listOf("a̧", "ã", "ɑ", "ɑ̧", "ɑ̃", "æ", "à", "â", "ä"),
        "e" to listOf("ə", "ə̧", "ə̃", "ɛ", "ɛ̧", "ɛ̃", "œ", "æ", "é", "è", "ê", "ë"),
        "i" to listOf("i̧", "ĩ", "ɨ", "ɨ̧", "ɨ̃", "ɩ", "î", "ï"),
        "o" to listOf("ø", "ø̧", "ø̃", "ɵ", "ɔ", "ɔ̧", "ɔ̃", "ɤ", "ɤ̧", "ɤ̃", "ô", "ö"),
        "u" to listOf("u̧", "ũ", "ʉ", "ʉ̧", "ʉ̃", "ʊ", "û", "ü"),
        "b" to listOf("ɓ", "β"),
        "d" to listOf("ɗ", "ɖ"),
        "g" to listOf("ɣ", "ɠ"),
        "n" to listOf("ŋ", "ɲ", "ɳ"),
        "y" to listOf("ƴ"),
        "c" to listOf("ʔ", "ʃ", "ç"),
        "k" to listOf("ʔ", "ƙ"),
        "s" to listOf("ʃ", "ɬ"),
        "z" to listOf("ʒ", "ɮ"),
        "l" to listOf("ɬ", "ɮ", "ɭ"),
        "r" to listOf("ɾ", "ɽ"),
        "v" to listOf("ʋ", "ⱱ"),
        "w" to listOf("ʍ", "ⱳ")
    )

    private val azertyRows = listOf(
        listOf("a", "z", "e", "r", "t", "y", "u", "i", "o", "p"),
        listOf("q", "s", "d", "f", "g", "h", "j", "k", "l", "m"),
        listOf("SHIFT", "w", "x", "c", "v", "b", "n", "ʔ", "DEL"),
        listOf("SYM", "GLOBE", "SPACE", ".", "ENTER")
    )

    private val symbolRows = listOf(
        listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"),
        listOf("ə", "ɛ", "ø", "ɔ", "ɤ", "ɨ", "ʉ", "ɑ", "ɓ", "ɗ"),
        listOf("SHIFT", "ŋ", "ɲ", "ɣ", "ƴ", "ʃ", "ʒ", "ʋ", "ʔ", "DEL"),
        listOf("SYM", "GLOBE", "SPACE", ",", "ENTER")
    )

    override fun onCreateInputView(): View {
        rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#1B1C1E"))
            setPadding(8, 10, 8, 16)
        }
        buildKeyboard()
        return rootLayout
    }

    private fun buildKeyboard() {
        rootLayout.removeAllViews()

        val scroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(4, 0, 4, 10)
        }
        for ((label, code) in diacritics) {
            val btn = createKeyButton(label, "#2D2F33", 17f)
            btn.setOnClickListener {
                vibrate()
                commitCombining(code)
            }
            val lp = LinearLayout.LayoutParams(125, 105).apply { setMargins(5, 0, 5, 0) }
            bar.addView(btn, lp)
        }
        scroll.addView(bar)
        rootLayout.addView(scroll)

        val rows = if (isSymbols) symbolRows else azertyRows
        for (row in rows) {
            val rowLayout = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            for (key in row) {
                val display = formatKeyLabel(key)
                val isSpecial = key in listOf("SHIFT", "DEL", "SYM", "GLOBE", "ENTER")
                val bg = if (isSpecial) "#2D2F33" else "#3C4043"
                val btn = createKeyButton(display, bg, if (isSpecial) 15f else 19f)

                val weight = when (key) {
                    "SPACE" -> 4.2f
                    "SHIFT", "DEL", "ENTER" -> 1.4f
                    else -> 1f
                }
                val lp = LinearLayout.LayoutParams(0, 125, weight).apply {
                    setMargins(5, 6, 5, 6)
                }

                btn.setOnClickListener {
                    vibrate()
                    handleKeyPress(key)
                }

                val variants = longPressMap[key.lowercase()]
                if (!variants.isNullOrEmpty()) {
                    btn.setOnLongClickListener {
                        vibrate()
                        showPopupVariants(btn, variants)
                        true
                    }
                }
                rowLayout.addView(btn, lp)
            }
            rootLayout.addView(rowLayout)
        }
    }

    private fun createKeyButton(text: String, hexColor: String, sizeSp: Float): Button {
        val shape = GradientDrawable().apply {
            cornerRadius = 18f
            setColor(Color.parseColor(hexColor))
        }
        return Button(this).apply {
            this.text = text
            textSize = sizeSp
            setTextColor(Color.WHITE)
            background = shape
            isAllCaps = false
            setPadding(0, 0, 0, 0)
        }
    }

    private fun formatKeyLabel(key: String): String = when (key) {
        "SHIFT" -> if (isShift) "⬆" else "⇧"
        "DEL" -> "⌫"
        "SYM" -> if (isSymbols) "ABC" else "AGLC"
        "GLOBE" -> "🌐"
        "SPACE" -> "AGLC Cameroun"
        "ENTER" -> "↵"
        else -> if (isShift) key.uppercase() else key
    }

    private fun handleKeyPress(key: String) {
        val ic = currentInputConnection ?: return
        when (key) {
            "SHIFT" -> { isShift = !isShift; buildKeyboard() }
            "SYM" -> { isSymbols = !isSymbols; buildKeyboard() }
            "DEL" -> ic.deleteSurroundingText(1, 0)
            "SPACE" -> ic.commitText(" ", 1)
            "ENTER" -> ic.commitText("\n", 1)
            "GLOBE" -> {
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                imm.showInputMethodPicker()
            }
            else -> {
                val out = if (isShift) key.uppercase() else key
                ic.commitText(out, 1)
                if (isShift) { isShift = false; buildKeyboard() }
            }
        }
    }

    private fun commitCombining(combining: String) {
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(2, 0)?.toString() ?: ""
        if (before.isNotEmpty() && combining.startsWith("\\u03")) {
            val combined = Normalizer.normalize(before + combining, Normalizer.Form.NFC)
            ic.deleteSurroundingText(before.length, 0)
            ic.commitText(combined, 1)
        } else {
            ic.commitText(combining, 1)
        }
    }

    private fun showPopupVariants(anchor: View, variants: List<String>) {
        val list = if (isShift) variants.map { it.uppercase() } else variants
        val dialog = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setItems(list.toTypedArray()) { _, which ->
                currentInputConnection?.commitText(list[which], 1)
                if (isShift) { isShift = false; buildKeyboard() }
            }
            .create()
        dialog.window?.apply {
            setType(WindowManager.LayoutParams.TYPE_APPLICATION_ATTACHED_DIALOG)
            attributes.token = anchor.windowToken
        }
        dialog.show()
    }

    private fun vibrate() {
        val v = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            v.vibrate(VibrationEffect.createOneShot(18, VibrationEffect.DEFAULT_AMPLITUDE))
        } else {
            @Suppress("DEPRECATION")
            v.vibrate(18)
        }
    }
}
