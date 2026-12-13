package com.pixora.studio.editors.effects

import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.pixora.studio.R
import com.pixora.studio.databinding.PanelBlurBinding
import com.pixora.studio.models.AppliedEffectNode
import com.pixora.studio.models.EffectParamKind
import com.pixora.studio.models.EffectParams
import com.pixora.studio.models.VisualEffectCategory
import com.pixora.studio.models.VisualEffectType
import com.pixora.studio.editors.EditorUiState
import com.pixora.studio.editors.EditorViewModel
import com.pixora.studio.adapters.AppliedEffectsAdapter
import com.pixora.studio.utilities.setSnappedValue
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.slider.Slider
import com.google.android.material.snackbar.Snackbar
import kotlin.math.roundToInt

class BlurStudioPanelController(
    private val activity: AppCompatActivity,
    private val binding: PanelBlurBinding,
    private val viewModel: EditorViewModel
) {

    private data class BlurSliderRow(
        val kind: EffectParamKind,
        val slider: Slider,
        val valueLabel: TextView
    )

    private val blurTypes: List<VisualEffectType> = VisualEffectType.entries.filter {
        it.category == VisualEffectCategory.BLUR
    }
    private val modePills = mutableMapOf<VisualEffectType, TextView>()
    private val dynamicSliderRows = mutableListOf<BlurSliderRow>()

    private var renderedNodeId: String? = null
    private var renderedNodeType: VisualEffectType? = null
    private var suppressCallbacks = false

    @SuppressLint("ClickableViewAccessibility")
    fun setup() {
        buildBlurModePills()

        binding.btnBlurTargetLayer.setOnClickListener { showTargetLayerDialog() }

        binding.btnBlurCompareHold.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    viewModel.setComparingBefore(true)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    viewModel.setComparingBefore(false)
                    true
                }
                else -> false
            }
        }

        binding.btnBlurClear.setOnClickListener {
            viewModel.clearTargetBlurEffects()
        }
        binding.btnBlurCancel.setOnClickListener {
            viewModel.setMaskEditingMode(false)
            viewModel.closeActiveToolPanel(commit = false)
        }
        binding.btnBlurApply.setOnClickListener {
            viewModel.setMaskEditingMode(false)
            viewModel.closeActiveToolPanel(commit = true)
        }
    }

    private fun buildBlurModePills() {
        val dp = activity.resources.displayMetrics.density
        binding.layoutBlurModes.removeAllViews()
        modePills.clear()

        blurTypes.forEach { blurType ->
            val pill = TextView(activity).apply {
                setText(blurType.labelRes)
                gravity = Gravity.CENTER
                textSize = 11f
                maxLines = 1
                setPadding((12 * dp).toInt(), (6 * dp).toInt(), (12 * dp).toInt(), (6 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    (32 * dp).toInt()
                ).apply { marginEnd = (6 * dp).toInt() }
                setBackgroundResource(R.drawable.bg_pill_dark)
                setTextColor(ContextCompat.getColor(activity, R.color.text_secondary))
                setOnClickListener {
                    val ok = viewModel.selectOrCreateBlurNode(activity, blurType)
                    if (!ok) {
                        val state = viewModel.uiState.value
                        val targetId = state.fxTargetLayerId ?: state.selectedOverlayLayerId
                        val isLocked = targetId != null && state.workingSnapshot.getOverlayLockMode(targetId).blocksEdit()
                        val msgRes = when {
                            targetId == null || !state.workingSnapshot.hasOverlayOrGroupId(targetId) ->
                                R.string.blur_no_selection_hint
                            isLocked -> R.string.layer_edit_locked_toast
                            else -> R.string.fx_incompatible_layer
                        }
                        Snackbar.make(binding.root, msgRes, Snackbar.LENGTH_SHORT).show()
                    }
                }
            }
            modePills[blurType] = pill
            binding.layoutBlurModes.addView(pill)
        }
    }

    fun render(state: EditorUiState) {
        suppressCallbacks = true
        try {
            val snap = state.workingSnapshot
            val targetId = state.fxTargetLayerId?.takeIf { snap.hasOverlayOrGroupId(it) }
                ?: state.selectedOverlayLayerId?.takeIf { snap.hasOverlayOrGroupId(it) }
            val targetName = if (targetId != null) {
                AppliedEffectsAdapter.resolveTargetName(activity, snap, targetId)
            } else {
                activity.getString(R.string.fx_target_none)
            }
            binding.btnBlurTargetLayer.text = activity.getString(R.string.fx_target_label, targetName)

            val activeBlur = state.activeEffectNode()
                ?.takeIf { it.type.category == VisualEffectCategory.BLUR && (targetId == null || it.targetLayerId == targetId) }
                ?: targetId?.let { tid ->
                    snap.effectStack.lastOrNull { it.targetLayerId == tid && it.type.category == VisualEffectCategory.BLUR }
                }

            val hasBlurOnTarget = targetId != null && snap.effectStack.any {
                it.targetLayerId == targetId && it.type.category == VisualEffectCategory.BLUR
            }
            binding.btnBlurClear.isEnabled = hasBlurOnTarget
            binding.btnBlurClear.alpha = if (hasBlurOnTarget) 1f else 0.45f

            val isLocked = targetId != null && snap.getOverlayLockMode(targetId).blocksEdit()
            modePills.forEach { (type, tv) ->
                stylePill(tv, activeBlur?.type == type)
                tv.alpha = if (targetId != null && !isLocked) 1f else 0.55f
            }

            if (targetId == null || isLocked) {
                binding.tvBlurNoSelectionHint.visibility = View.VISIBLE
                binding.tvBlurNoSelectionHint.setText(
                    if (isLocked) R.string.layer_edit_locked_toast else R.string.blur_no_selection_hint
                )
                binding.scrollBlurParams.visibility = View.GONE
                renderedNodeId = null
                renderedNodeType = null
                return
            }

            if (activeBlur == null) {
                binding.tvBlurNoSelectionHint.visibility = View.VISIBLE
                binding.tvBlurNoSelectionHint.setText(R.string.blur_no_selection_hint)
                binding.scrollBlurParams.visibility = View.GONE
                renderedNodeId = null
                renderedNodeType = null
                return
            }

            binding.tvBlurNoSelectionHint.visibility = View.GONE
            binding.scrollBlurParams.visibility = View.VISIBLE
            binding.tvBlurCenterHint.visibility =
                if (activeBlur.type.supportsPositioning) View.VISIBLE else View.GONE

            if (renderedNodeId != activeBlur.id || renderedNodeType != activeBlur.type) {
                rebuildSliders(activeBlur)
                renderedNodeId = activeBlur.id
                renderedNodeType = activeBlur.type
            } else {
                syncSliderValues(activeBlur.params)
            }
        } finally {
            suppressCallbacks = false
        }
    }

    private fun rebuildSliders(node: AppliedEffectNode) {
        val dp = activity.resources.displayMetrics.density
        binding.layoutBlurParamsContainer.removeAllViews()
        dynamicSliderRows.clear()

        node.type.controls
            .filter { it != EffectParamKind.COLOR && it != EffectParamKind.BLEND_MODE }
            .forEach { kind ->
                val spec = paramSpec(kind)
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        (36 * dp).toInt()
                    )
                }

                val labelTv = TextView(activity).apply {
                    setText(spec.labelRes)
                    setTextColor(ContextCompat.getColor(activity, R.color.text_secondary))
                    textSize = 11f
                    maxLines = 1
                    layoutParams = LinearLayout.LayoutParams(
                        (86 * dp).toInt(),
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                }

                val valueTv = TextView(activity).apply {
                    setTextColor(ContextCompat.getColor(activity, R.color.accent_coral))
                    textSize = 11f
                    gravity = Gravity.END
                    layoutParams = LinearLayout.LayoutParams(
                        (44 * dp).toInt(),
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                }

                val slider = Slider(activity).apply {
                    valueFrom = spec.min
                    valueTo = spec.max
                    stepSize = 1f
                    labelBehavior = com.google.android.material.slider.LabelFormatter.LABEL_GONE
                    thumbRadius = (6 * dp).toInt()
                    thumbTintList = ColorStateList.valueOf(ContextCompat.getColor(activity, R.color.text_primary))
                    trackHeight = (3 * dp).toInt()
                    trackActiveTintList = ColorStateList.valueOf(ContextCompat.getColor(activity, R.color.accent_coral))
                    trackInactiveTintList = ColorStateList.valueOf(ContextCompat.getColor(activity, R.color.border_hairline))
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }

                val initialVal = readParamValue(node.params, kind).coerceIn(spec.min, spec.max)
                slider.setSnappedValue(initialVal)
                valueTv.text = formatParamValue(kind, initialVal)

                slider.addOnChangeListener { _, newVal, fromUser ->
                    if (fromUser && !suppressCallbacks) {
                        valueTv.text = formatParamValue(kind, newVal)
                        viewModel.updateActiveEffectParams(immediate = false) { p ->
                            writeParamValue(p, kind, newVal)
                        }
                    }
                }
                slider.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
                    override fun onStartTrackingTouch(s: Slider) = Unit
                    override fun onStopTrackingTouch(s: Slider) {
                        viewModel.updateActiveEffectParams(immediate = true) { p ->
                            writeParamValue(p, kind, s.value)
                        }
                    }
                })

                row.addView(labelTv)
                row.addView(slider)
                row.addView(valueTv)
                binding.layoutBlurParamsContainer.addView(row)
                dynamicSliderRows.add(BlurSliderRow(kind, slider, valueTv))
            }
    }

    private fun syncSliderValues(params: EffectParams) {
        dynamicSliderRows.forEach { row ->
            val spec = paramSpec(row.kind)
            val v = readParamValue(params, row.kind).coerceIn(spec.min, spec.max)
            row.slider.setSnappedValue(v)
            row.valueLabel.text = formatParamValue(row.kind, v)
        }
    }

    private fun showTargetLayerDialog() {
        val state = viewModel.uiState.value
        val snap = state.workingSnapshot
        val candidates = snap.effectiveOverlayOrder().asReversed().mapNotNull { id ->
            val label = AppliedEffectsAdapter.resolveTargetName(activity, snap, id)
            if (snap.hasOverlayOrGroupId(id)) id to label else null
        }

        if (candidates.isEmpty()) {
            Snackbar.make(binding.root, R.string.blur_no_selection_hint, Snackbar.LENGTH_SHORT).show()
            return
        }

        val labels = candidates.map { it.second }.toTypedArray()
        val checked = candidates.indexOfFirst { it.first == state.fxTargetLayerId }.coerceAtLeast(0)

        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.layers_title)
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                viewModel.selectEffectTargetLayer(candidates[which].first)
                dialog.dismiss()
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun stylePill(view: TextView, active: Boolean) {
        view.setBackgroundResource(if (active) R.drawable.bg_pill_coral else R.drawable.bg_pill_dark)
        view.setTextColor(
            ContextCompat.getColor(
                activity,
                if (active) R.color.text_primary else R.color.text_secondary
            )
        )
    }

    private data class ParamSpec(@StringRes val labelRes: Int, val min: Float, val max: Float)

    private fun paramSpec(kind: EffectParamKind): ParamSpec = when (kind) {
        EffectParamKind.INTENSITY -> ParamSpec(R.string.fx_param_intensity, 0f, 100f)
        EffectParamKind.OPACITY -> ParamSpec(R.string.fx_param_opacity, 0f, 100f)
        EffectParamKind.RADIUS -> ParamSpec(R.string.fx_param_radius, 0f, 100f)
        EffectParamKind.DISTANCE -> ParamSpec(R.string.fx_param_distance, 0f, 100f)
        EffectParamKind.ANGLE -> ParamSpec(R.string.fx_param_angle, -180f, 180f)
        EffectParamKind.STRENGTH -> ParamSpec(R.string.fx_param_strength, 0f, 100f)
        EffectParamKind.FEATHER -> ParamSpec(R.string.fx_param_feather, 0f, 100f)
        EffectParamKind.THRESHOLD -> ParamSpec(R.string.fx_param_threshold, 0f, 100f)
        EffectParamKind.MASK_REFINEMENT -> ParamSpec(R.string.fx_param_mask_refinement, 0f, 100f)
        EffectParamKind.CENTER_X -> ParamSpec(R.string.fx_param_center_x, 0f, 100f)
        EffectParamKind.CENTER_Y -> ParamSpec(R.string.fx_param_center_y, 0f, 100f)
        else -> ParamSpec(R.string.fx_param_intensity, 0f, 100f)
    }

    private fun readParamValue(p: EffectParams, kind: EffectParamKind): Float = when (kind) {
        EffectParamKind.INTENSITY -> p.intensity
        EffectParamKind.OPACITY -> p.opacity
        EffectParamKind.RADIUS -> p.radius
        EffectParamKind.DISTANCE -> p.distance
        EffectParamKind.ANGLE -> p.angle
        EffectParamKind.STRENGTH -> p.strength
        EffectParamKind.FEATHER -> p.feather
        EffectParamKind.THRESHOLD -> p.threshold
        EffectParamKind.MASK_REFINEMENT -> p.maskRefinement
        EffectParamKind.CENTER_X -> p.centerX * 100f
        EffectParamKind.CENTER_Y -> p.centerY * 100f
        else -> 0f
    }

    private fun writeParamValue(p: EffectParams, kind: EffectParamKind, value: Float): EffectParams = when (kind) {
        EffectParamKind.INTENSITY -> p.copy(intensity = value)
        EffectParamKind.OPACITY -> p.copy(opacity = value)
        EffectParamKind.RADIUS -> p.copy(radius = value)
        EffectParamKind.DISTANCE -> p.copy(distance = value)
        EffectParamKind.ANGLE -> p.copy(angle = value)
        EffectParamKind.STRENGTH -> p.copy(strength = value)
        EffectParamKind.FEATHER -> p.copy(feather = value)
        EffectParamKind.THRESHOLD -> p.copy(threshold = value)
        EffectParamKind.MASK_REFINEMENT -> p.copy(maskRefinement = value)
        EffectParamKind.CENTER_X -> p.copy(centerX = (value / 100f).coerceIn(0f, 1f))
        EffectParamKind.CENTER_Y -> p.copy(centerY = (value / 100f).coerceIn(0f, 1f))
        else -> p
    }

    private fun formatParamValue(kind: EffectParamKind, value: Float): String = when (kind) {
        EffectParamKind.ANGLE -> "${value.roundToInt()}°"
        EffectParamKind.OPACITY, EffectParamKind.CENTER_X, EffectParamKind.CENTER_Y -> "${value.roundToInt()}%"
        else -> value.roundToInt().toString()
    }
}
