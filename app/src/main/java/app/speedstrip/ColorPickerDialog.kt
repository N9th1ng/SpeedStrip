package app.speedstrip

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView

/** Small color picker: preset swatches + opacity slider + #AARRGGBB field, with a live strip preview. */
object ColorPickerDialog {
    private val PRESETS = intArrayOf(
        0xFF00C853.toInt(), 0xFF64DD17.toInt(), 0xFF00E5FF.toInt(), 0xFF2979FF.toInt(),
        0xFFFFD600.toInt(), 0xFFFFAB00.toInt(), 0xFFFF6D00.toInt(), 0xFFFF1744.toInt(),
        0xFFD50000.toInt(), 0xFFD500F9.toInt(), 0xFFFFFFFF.toInt(), 0xFF000000.toInt(),
    )

    fun show(context: Context, title: String, initial: Int, onPicked: (Int) -> Unit) {
        val density = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        var rgb = initial or 0xFF000000.toInt()
        var alphaPercent = Color.alpha(initial) * 100 / 255
        fun current() = (rgb and 0x00FFFFFF) or ((alphaPercent * 255 / 100) shl 24)

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), 0)
        }

        val preview = GradientStripView(context).apply {
            setBackgroundColor(0xFF202020.toInt())
            setStripColor(initial, animate = false)
        }
        root.addView(preview, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(56)))

        val hex = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            filters = arrayOf(InputFilter.LengthFilter(9))
            hint = "#AARRGGBB"
        }
        val alphaLabel = TextView(context)
        val alphaBar = SeekBar(context).apply { max = 100 }

        var syncing = false
        fun refresh(updateHex: Boolean) {
            val c = current()
            preview.setStripColor(c, animate = false)
            alphaLabel.text = "Непрозрачность: $alphaPercent %"
            if (alphaBar.progress != alphaPercent) alphaBar.progress = alphaPercent
            if (updateHex) {
                syncing = true
                hex.setText(String.format("#%08X", c))
                syncing = false
            }
        }

        val grid = GridLayout(context).apply { columnCount = 6 }
        PRESETS.forEach { swatch ->
            grid.addView(View(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(swatch)
                    setStroke(dp(1), Color.GRAY)
                }
                setOnClickListener {
                    rgb = swatch
                    refresh(updateHex = true)
                }
            }, GridLayout.LayoutParams().apply {
                width = dp(40); height = dp(40)
                setMargins(dp(6), dp(6), dp(6), dp(6))
            })
        }
        root.addView(grid, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(8) })

        root.addView(alphaLabel)
        root.addView(alphaBar)
        root.addView(hex)

        alphaBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                alphaPercent = progress
                refresh(updateHex = true)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
        })
        hex.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable) {
                if (syncing) return
                val parsed = parseColor(s.toString()) ?: return
                rgb = parsed or 0xFF000000.toInt()
                alphaPercent = Color.alpha(parsed) * 100 / 255
                refresh(updateHex = false)
            }
            override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) = Unit
        })
        refresh(updateHex = true)

        AlertDialog.Builder(context)
            .setTitle(title)
            .setView(root)
            .setPositiveButton("OK") { _, _ -> onPicked(current()) }
            .setNegativeButton("Отмена", null)
            .show()
    }

    /** Accepts #RRGGBB or #AARRGGBB; returns null for anything else. */
    private fun parseColor(text: String): Int? {
        val t = text.trim().removePrefix("#")
        if (t.length != 6 && t.length != 8) return null
        val v = t.toLongOrNull(16) ?: return null
        return if (t.length == 6) (0xFF000000L or v).toInt() else v.toInt()
    }
}
