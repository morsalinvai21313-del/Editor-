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
import com.pixora.studio.databinding.SheetProjectEntryBinding
import com.pixora.studio.models.PixoraCanvasBgOption
import com.pixora.studio.models.PixoraCanvasPreset
import com.pixora.studio.models.PixoraProjectConfig
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.snackbar.Snackbar
import kotlin.math.roundToInt

class ProjectEntryBottomSheet : BottomSheetDialogFragment() {

    interface Listener {
        fun onCreateBlankProject(config: PixoraProjectConfig)
        fun onImportPixoraProject()
        fun onOpenGalleryPhoto()
    }

    private var _binding: SheetProjectEntryBinding? = null
    private val binding get() = _binding!!

    private var selectedPreset: PixoraCanvasPreset = PixoraCanvasPreset.SQUARE_1_1
    private var selectedBgOption: PixoraCanvasBgOption = PixoraCanvasBgOption.TRANSPARENT
    private var customBgColor: Int = 0xFF1F2430.toInt()
    private var suppressDimWatcher = false

    private val presetPills = mutableMapOf<PixoraCanvasPreset, TextView>()
    private val bgOptionPills = mutableMapOf<PixoraCanvasBgOption, TextView>()
    private val customSwatchViews = mutableListOf<Pair<Int, View>>()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = SheetProjectEntryBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        com.pixora.studio.utilities.InsetsHelper.applyBottomSheetInsets(binding.root)

        buildPresetPills()
        buildBgOptionPills()
        buildCustomColorSwatches()
        setupListeners()
        renderConfigState()

        val startDirectlyInSetup = arguments?.getBoolean(ARG_START_IN_SETUP, false) ?: false
        showStep(if (startDirectlyInSetup) Step.CONFIG else Step.OPTIONS)
    }

    private fun setupListeners() {
        binding.cardNewProject.setOnClickListener {
            showStep(Step.CONFIG)
        }
        binding.cardImportProject.setOnClickListener {
            dismiss()
            (activity as? Listener)?.onImportPixoraProject()
        }
        binding.btnQuickOpenGallery.setOnClickListener {
            dismiss()
            (activity as? Listener)?.onOpenGalleryPhoto()
        }
        binding.btnConfigBack.setOnClickListener {
            showStep(Step.OPTIONS)
        }

        val dimWatcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (suppressDimWatcher) return
                val w = binding.etCanvasWidth.text?.toString()?.toIntOrNull()
                val h = binding.etCanvasHeight.text?.toString()?.toIntOrNull()
                if (w != null && h != null && (w != selectedPreset.defaultWidth || h != selectedPreset.defaultHeight)) {
                    selectedPreset = PixoraCanvasPreset.CUSTOM
                    renderPresetPills()
                }
            }
        }
        binding.etCanvasWidth.addTextChangedListener(dimWatcher)
        binding.etCanvasHeight.addTextChangedListener(dimWatcher)

        binding.btnCreateBlankCanvas.setOnClickListener {
            val width = binding.etCanvasWidth.text?.toString()?.trim()?.toIntOrNull()
            val height = binding.etCanvasHeight.text?.toString()?.trim()?.toIntOrNull()
            if (width == null || height == null || width !in 64..8192 || height !in 64..8192) {
                Snackbar.make(binding.root, R.string.canvas_invalid_dims, Snackbar.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            val name = binding.etProjectName.text?.toString()?.trim().orEmpty()
                .ifBlank { getString(R.string.canvas_name_hint) }
            val isTransparent = selectedBgOption == PixoraCanvasBgOption.TRANSPARENT
            val bgColor = when (selectedBgOption) {
                PixoraCanvasBgOption.TRANSPARENT -> Color.TRANSPARENT
                PixoraCanvasBgOption.CUSTOM -> customBgColor
                else -> selectedBgOption.colorInt
            }

            val config = PixoraProjectConfig(
                projectName = name,
                canvasWidth = width,
                canvasHeight = height,
                preset = selectedPreset,
                backgroundColor = bgColor,
                isTransparentBackground = isTransparent
            )
            dismiss()
            (activity as? Listener)?.onCreateBlankProject(config)
        }
    }

    private fun buildPresetPills() {
        val dp = resources.displayMetrics.density
        binding.layoutCanvasPresets.removeAllViews()
        presetPills.clear()
        PixoraCanvasPreset.entries.forEach { preset ->
            val pill = createPillView(getString(preset.labelRes), dp).apply {
                setOnClickListener {
                    selectedPreset = preset
                    if (preset != PixoraCanvasPreset.CUSTOM) {
                        suppressDimWatcher = true
                        binding.etCanvasWidth.setText(preset.defaultWidth.toString())
                        binding.etCanvasHeight.setText(preset.defaultHeight.toString())
                        suppressDimWatcher = false
                    }
                    renderPresetPills()
                }
            }
            presetPills[preset] = pill
            binding.layoutCanvasPresets.addView(pill)
        }
    }

    private fun buildBgOptionPills() {
        val dp = resources.displayMetrics.density
        binding.layoutCanvasBgOptions.removeAllViews()
        bgOptionPills.clear()
        PixoraCanvasBgOption.entries.forEach { option ->
            val pill = createPillView(getString(option.labelRes), dp).apply {
                setOnClickListener {
                    selectedBgOption = option
                    renderBgOptions()
                }
            }
            bgOptionPills[option] = pill
            binding.layoutCanvasBgOptions.addView(pill)
        }
    }

    private fun buildCustomColorSwatches() {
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
        binding.layoutCustomBgSwatches.removeAllViews()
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
            binding.layoutCustomBgSwatches.addView(swatch)
        }
    }

    private fun renderConfigState() {
        suppressDimWatcher = true
        binding.etCanvasWidth.setText(selectedPreset.defaultWidth.toString())
        binding.etCanvasHeight.setText(selectedPreset.defaultHeight.toString())
        suppressDimWatcher = false
        renderPresetPills()
        renderBgOptions()
    }

    private fun renderPresetPills() {
        presetPills.forEach { (preset, tv) ->
            stylePill(tv, preset == selectedPreset)
        }
    }

    private fun renderBgOptions() {
        bgOptionPills.forEach { (option, tv) ->
            stylePill(tv, option == selectedBgOption)
        }
        binding.scrollCustomBgSwatches.visibility =
            if (selectedBgOption == PixoraCanvasBgOption.CUSTOM) View.VISIBLE else View.GONE

        val dp = resources.displayMetrics.density
        customSwatchViews.forEach { (colorInt, view) ->
            val isSelected = selectedBgOption == PixoraCanvasBgOption.CUSTOM && customBgColor == colorInt
            view.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(colorInt)
                setStroke(
                    if (isSelected) (2.5f * dp).roundToInt() else (1 * dp).roundToInt(),
                    if (isSelected) ContextCompat.getColor(requireContext(), R.color.accent_coral)
                    else ContextCompat.getColor(requireContext(), R.color.border_hairline)
                )
            }
        }
    }

    private fun showStep(step: Step) {
        binding.projectOptionsContainer.visibility = if (step == Step.OPTIONS) View.VISIBLE else View.GONE
        binding.canvasConfigContainer.visibility = if (step == Step.CONFIG) View.VISIBLE else View.GONE
    }

    private fun createPillView(label: String, dp: Float): TextView {
        return TextView(requireContext()).apply {
            text = label
            textSize = 12f
            gravity = Gravity.CENTER
            minHeight = (36 * dp).roundToInt()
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

    private enum class Step { OPTIONS, CONFIG }

    companion object {
        const val TAG = "ProjectEntryBottomSheet"
        private const val ARG_START_IN_SETUP = "arg_start_in_setup"

        fun newInstance(startInSetup: Boolean = false): ProjectEntryBottomSheet {
            return ProjectEntryBottomSheet().apply {
                arguments = Bundle().apply {
                    putBoolean(ARG_START_IN_SETUP, startInSetup)
                }
            }
        }
    }
}
