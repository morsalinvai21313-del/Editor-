package com.example.ui.editor

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.WindowManager
import androidx.core.content.ContextCompat
import com.example.R
import com.example.databinding.DialogColorPickerBinding
import com.example.engine.ColorStudioManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlin.math.min
import kotlin.math.roundToInt

object ColorPickerDialogHelper {

    fun show(
        context: Context,
        initialColor: Int,
        titleRes: Int = R.string.color_picker_title,
        onSavedToPalette: ((Int) -> Unit)? = null,
        onColorApplied: (Int) -> Unit
    ) {
        val binding = DialogColorPickerBinding.inflate(LayoutInflater.from(context))
        var currentColor = initialColor or (0xFF shl 24)
        var updatingInternally = false

        fun syncControls(colorInt: Int, updatePicker: Boolean, updateHex: Boolean) {
            updatingInternally = true
            currentColor = colorInt
            binding.viewColorPreview.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 10f * context.resources.displayMetrics.density
                setColor(colorInt)
                setStroke(2, ContextCompat.getColor(context, R.color.border_hairline))
            }

            val r = ColorStudioManager.red(colorInt)
            val g = ColorStudioManager.green(colorInt)
            val b = ColorStudioManager.blue(colorInt)
            binding.sliderColorR.value = r.toFloat()
            binding.sliderColorG.value = g.toFloat()
            binding.sliderColorB.value = b.toFloat()
            binding.tvColorRVal.text = r.toString()
            binding.tvColorGVal.text = g.toString()
            binding.tvColorBVal.text = b.toString()

            if (updateHex) {
                val hex = ColorStudioManager.formatHexColor(colorInt, includeAlpha = false)
                if (binding.etHexInput.text?.toString() != hex) {
                    binding.etHexInput.setText(hex)
                }
            }
            if (updatePicker) {
                binding.colorSquarePicker.setColor(colorInt)
            }
            updatingInternally = false
        }

        syncControls(currentColor, updatePicker = true, updateHex = true)

        binding.colorSquarePicker.onColorChanged = { picked ->
            if (!updatingInternally) {
                syncControls(picked, updatePicker = false, updateHex = true)
            }
        }

        val rgbListener = { _: Any, _: Float, fromUser: Boolean ->
            if (fromUser && !updatingInternally) {
                val r = binding.sliderColorR.value.roundToInt()
                val g = binding.sliderColorG.value.roundToInt()
                val b = binding.sliderColorB.value.roundToInt()
                syncControls(ColorStudioManager.rgb(r, g, b), updatePicker = true, updateHex = true)
            }
        }
        binding.sliderColorR.addOnChangeListener { s, v, f -> rgbListener(s, v, f) }
        binding.sliderColorG.addOnChangeListener { s, v, f -> rgbListener(s, v, f) }
        binding.sliderColorB.addOnChangeListener { s, v, f -> rgbListener(s, v, f) }

        binding.etHexInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (updatingInternally) return
                val parsed = ColorStudioManager.parseHexColor(s?.toString().orEmpty()) ?: return
                syncControls(parsed, updatePicker = true, updateHex = false)
            }
        })

        binding.btnSaveCustomColor.setOnClickListener {
            ColorStudioManager.saveColorToPalette(context, currentColor)
            onSavedToPalette?.invoke(currentColor)
            binding.btnSaveCustomColor.setText(R.string.action_apply)
        }

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(titleRes)
            .setView(binding.root)
            .setPositiveButton(R.string.action_apply) { _, _ ->
                ColorStudioManager.recordRecentColor(context, currentColor)
                onColorApplied(currentColor)
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()

        dialog.window?.let { win ->
            val dm = context.resources.displayMetrics
            val maxDialogWidth = (520f * dm.density).roundToInt()
            val pad = (28f * dm.density).roundToInt()
            val targetW = min(dm.widthPixels - pad, maxDialogWidth)
            if (targetW > 0) {
                win.setLayout(targetW, WindowManager.LayoutParams.WRAP_CONTENT)
            }
            @Suppress("DEPRECATION")
            win.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
    }
}
