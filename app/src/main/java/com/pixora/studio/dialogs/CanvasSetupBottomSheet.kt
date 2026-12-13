package com.pixora.studio.dialogs

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.pixora.studio.R
import com.pixora.studio.databinding.SheetCanvasSetupBinding
import com.pixora.studio.models.PixoraCanvasBgOption
import com.pixora.studio.models.PixoraCanvasPreset
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.snackbar.Snackbar
import kotlin.math.roundToInt

class CanvasSetupBottomSheet : BottomSheetDialogFragment() {

    interface Listener {
        fun onUpdateCanvasConfig(
            width: Int,
            height: Int,
            backgroundColor: Int,
            isTransparent: Boolean,
            projectName: String
        )
    }

    private var _binding: SheetCanvasSetupBinding? = null
    private val binding get() = _binding!!

    private var selectedPreset: PixoraCanvasPreset = PixoraCanvasPreset.SQUARE_1_1
    private var selectedBgOption: PixoraCanvasBgOption = PixoraCanvasBgOption.TRANSPARENT
    private var customBgColor: Int = 0xFF1F2430.toInt()
    private var suppressWatcher = false

    private val presetPills = mutableMapOf<PixoraCanvasPreset, TextView>()
    private val bgOptionPills = mutableMapOf<PixoraCanvasBgOption, TextView>()
    private val customSwatchViews = mutableListOf<Pair<Int, View>>()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = SheetCanvasSetupBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        com.pixora.studio.utilities.InsetsHelper.applyBottomSheetInsets(binding.root)

        val initName = arguments?.getString(ARG_NAME).orEmpty().ifBlank { getString(R.string.canvas_name_hint) }
        val initW = arguments?.getInt(ARG_WIDTH, 1080) ?: 1080
        val initH = arguments?.getInt(ARG_HEIGHT, 1080) ?: 1080
        val initBg = arguments?.getInt(ARG_BG_COLOR, Color.TRANSPARENT) ?: Color.TRANSPARENT
        val initTransparent = arguments?.getBoolean(ARG_TRANSPARENT, false) ?: false

        selectedPreset = PixoraCanvasPreset.entries.firstOrNull {
            it != PixoraCanvasPreset.CUSTOM && it.defaultWidth == initW && it.defaultHeight == initH
        } ?: PixoraCanvasPreset.CUSTOM

        selectedBgOption = if (initTransparent) {
            PixoraCanvasBgOption.TRANSPARENT
        } else {
            PixoraCanvasBgOption.entries.firstOrNull {
                !it.isTransparent && it != PixoraCanvasBgOption.CUSTOM && it.colorInt == initBg
            } ?: run {
                customBgColor = initBg
                PixoraCanvasBgOption.CUSTOM
            }
        }

        buildPresetPills()
        buildBgOptionPills()
        buildCustomSwatches()

        suppressWatcher = true
        binding.etSetupProjectName.setText(initName)
        binding.etSetupWidth.setText(initW.toString())
        binding.etSetupHeight.setText(initH.toString())
        suppressWatcher = false

        renderState()
        setupListeners()
    }

    private fun setupListeners() {
        val dimWatcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (suppressWatcher) return
                val w = binding.etSetupWidth.text?.toString()?.toIntOrNull()
                val h = binding.etSetupHeight.text?.toString()?.toIntOrNull()
                if (w != null && h != null && (w != selectedPreset.defaultWidth || h != selectedPreset.defaultHeight)) {
                    selectedPreset = PixoraCanvasPreset.CUSTOM
                    renderPresets()
                }
            }
        }
        binding.etSetupWidth.addTextChangedListener(dimWatcher)
        binding.etSetupHeight.addTextChangedListener(dimWatcher)

        binding.btnApplyCanvasSetup.setOnClickListener {
            val w = binding.etSetupWidth.text?.toString()?.trim()?.toIntOrNull()
            val h = binding.etSetupHeight.text?.toString()?.trim()?.toIntOrNull()
            if (w == null || h == null || w !in 64..8192 || h !in 64..8192) {
                Snackbar.make(binding.root, R.string.canvas_invalid_dims, Snackbar.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val name = binding.etSetupProjectName.text?.toString()?.trim().orEmpty()
                .ifBlank { getString(R.string.canvas_name_hint) }
            val isTransparent = selectedBgOption == PixoraCanvasBgOption.TRANSPARENT
            val bgColor = when (selectedBgOption) {
                PixoraCanvasBgOption.TRANSPARENT -> Color.TRANSPARENT
                PixoraCanvasBgOption.CUSTOM -> customBgColor
                else -> selectedBgOption.colorInt
            }
            dismiss()
            (activity as? Listener)?.onUpdateCanvasConfig(
                width = w,
                height = h,
                backgroundColor = bgColor,
                isTransparent = isTransparent,
                projectName = name
            )
        }
    }

    private fun buildPresetPills() {
        val dp = resources.displayMetrics.density
        binding.layoutSetupPresets.removeAllViews()
        presetPills.clear()
        PixoraCanvasPreset.entries.forEach { preset ->
            val pill = createPill(getString(preset.labelRes), dp).apply {
                setOnClickListener {
                    selectedPreset = preset
                    if (preset != PixoraCanvasPreset.CUSTOM) {
                        suppressWatcher = true
                        binding.etSetupWidth.setText(preset.defaultWidth.toString())
                        binding.etSetupHeight.setText(preset.defaultHeight.toString())
                        suppressWatcher = false
                    }
                    renderPresets()
                }
            }
            presetPills[preset] = pill
            binding.layoutSetupPresets.addView(pill)
        }
    }

    private fun buildBgOptionPills() {
        val dp = resources.displayMetrics.density
        binding.layoutSetupBgOptions.removeAllViews()
        bgOptionPills.clear()
        PixoraCanvasBgOption.entries.forEach { option ->
            val pill = createPill(getString(option.labelRes), dp).apply {
                setOnClickListener {
                    selectedBgOption = option
                    renderBgOptions()
                }
            }
            bgOptionPills[option] = pill
            binding.layoutSetupBgOptions.addView(pill)
        }
    }

    private fun buildCustomSwatches() {
        val dp = resources.displayMetrics.density
        val colors = listOf(
            0xFF1F2430.toInt(),
            0xFF14213D.toInt(),
            0xFF2B193D.toInt(),
            0xFF0F2C2E.toInt(),
            0xFF3E1F27.toInt(),
            0xFFE7E2DA.toInt(),
            0xFFFF525A.toInt(),
            0xFF8B5CF6.toInt()
        )
        binding.layoutSetupCustomSwatches.removeAllViews()
        customSwatchViews.clear()
        colors.forEach { colorInt ->
            val sizePx = (34 * dp).roundToInt()
            val swatch = View(requireContext()).apply {
                layoutParams = LinearLayout.LayoutParams(sizePx, sizePx).apply {
                    marginEnd = (10 * dp).roundToInt()
                }
                setOnClickListener {
                    customBgColor = colorInt
                    selectedBgOption = PixoraCanvasBgOption.CUSTOM
                    renderBgOptions()
                }
            }
            customSwatchViews.add(colorInt to swatch)
            binding.layoutSetupCustomSwatches.addView(swatch)
        }
        val pickerBtn = createPill(getString(R.string.bg_custom_color), dp).apply {
            setBackgroundResource(R.drawable.bg_pill_dark)
            setTextColor(ContextCompat.getColor(requireContext(), R.color.accent_violet_soft))
            setOnClickListener {
                ColorPickerDialogHelper.show(
                    context = requireContext(),
                    initialColor = customBgColor,
                    titleRes = R.string.bg_custom_color
                ) { picked ->
                    customBgColor = picked or (0xFF shl 24)
                    selectedBgOption = PixoraCanvasBgOption.CUSTOM
                    renderBgOptions()
                }
            }
        }
        binding.layoutSetupCustomSwatches.addView(pickerBtn)
    }

    private fun renderState() {
        renderPresets()
        renderBgOptions()
    }

    private fun renderPresets() {
        presetPills.forEach { (p, tv) -> stylePill(tv, p == selectedPreset) }
    }

    private fun renderBgOptions() {
        bgOptionPills.forEach { (o, tv) -> stylePill(tv, o == selectedBgOption) }
        binding.scrollSetupCustomSwatches.visibility =
            if (selectedBgOption == PixoraCanvasBgOption.CUSTOM) View.VISIBLE else View.GONE
        val dp = resources.displayMetrics.density
        customSwatchViews.forEach { (colorInt, view) ->
            val active = selectedBgOption == PixoraCanvasBgOption.CUSTOM && customBgColor == colorInt
            view.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(colorInt)
                setStroke(
                    if (active) (2.5f * dp).roundToInt() else (1 * dp).roundToInt(),
                    if (active) ContextCompat.getColor(requireContext(), R.color.accent_coral)
                    else ContextCompat.getColor(requireContext(), R.color.border_hairline)
                )
            }
        }
    }

    private fun createPill(label: String, dp: Float): TextView {
        return TextView(requireContext()).apply {
            text = label
            textSize = 12f
            gravity = Gravity.CENTER
            setPadding((14 * dp).roundToInt(), 0, (14 * dp).roundToInt(), 0)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                (36 * dp).roundToInt()
            ).apply {
                marginEnd = (8 * dp).roundToInt()
            }
        }
    }

    private fun stylePill(view: TextView, active: Boolean) {
        view.setBackgroundResource(if (active) R.drawable.bg_pill_coral else R.drawable.bg_pill_dark)
        view.setTextColor(
            ContextCompat.getColor(
                requireContext(),
                if (active) R.color.text_primary else R.color.text_secondary
            )
        )
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        const val TAG = "CanvasSetupBottomSheet"
        private const val ARG_NAME = "arg_name"
        private const val ARG_WIDTH = "arg_width"
        private const val ARG_HEIGHT = "arg_height"
        private const val ARG_BG_COLOR = "arg_bg_color"
        private const val ARG_TRANSPARENT = "arg_transparent"

        fun newInstance(
            projectName: String,
            width: Int,
            height: Int,
            backgroundColor: Int,
            isTransparent: Boolean
        ): CanvasSetupBottomSheet {
            return CanvasSetupBottomSheet().apply {
                arguments = Bundle().apply {
                    putString(ARG_NAME, projectName)
                    putInt(ARG_WIDTH, width)
                    putInt(ARG_HEIGHT, height)
                    putInt(ARG_BG_COLOR, backgroundColor)
                    putBoolean(ARG_TRANSPARENT, isTransparent)
                }
            }
        }
    }
}
