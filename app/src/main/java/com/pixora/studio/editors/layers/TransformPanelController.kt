package com.pixora.studio.editors.layers

import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.pixora.studio.R
import com.pixora.studio.databinding.PanelTransformBinding
import com.pixora.studio.editors.canvas.ObjectTransformManager
import com.pixora.studio.models.ContextualToolActionId
import com.pixora.studio.editors.EditorUiState
import com.pixora.studio.editors.EditorViewModel
import com.pixora.studio.utilities.setSnappedValue
import kotlin.math.min
import kotlin.math.roundToInt

class TransformPanelController(
    private val activity: AppCompatActivity,
    private val binding: PanelTransformBinding,
    private val viewModel: EditorViewModel
) {

    private var showingAlignTab = false
    private var suppressCallbacks = false
    private var fineStepPx: Float = 1f

    fun setup() {
        binding.tabTransformSize.setOnClickListener { switchSubTab(alignTab = false) }
        binding.tabTransformAlign.setOnClickListener { switchSubTab(alignTab = true) }

        binding.btnTransformAspectLock.setOnClickListener {
            val info = viewModel.uiState.value.selectedTransformInfo() ?: return@setOnClickListener
            viewModel.setTransformAspectLocked(!info.aspectLocked)
        }

        binding.btnTransformFlipH.setOnClickListener {
            viewModel.setTransformFlip(horizontal = true, vertical = false)
        }
        binding.btnTransformFlipV.setOnClickListener {
            viewModel.setTransformFlip(horizontal = false, vertical = true)
        }

        binding.btnTransformRotMinus90.setOnClickListener {
            viewModel.setTransformRotation(-90f, isDelta = true)
        }
        binding.btnTransformRotPlus90.setOnClickListener {
            viewModel.setTransformRotation(90f, isDelta = true)
        }
        binding.btnTransformRot180.setOnClickListener {
            viewModel.setTransformRotation(180f, isDelta = true)
        }
        binding.btnTransformRotReset.setOnClickListener {
            viewModel.setTransformRotation(0f, isDelta = false)
        }
        binding.btnTransformResetAll.setOnClickListener {
            viewModel.resetSelectedTransform()
        }

        setupNumericFieldsAndSteppers()

        binding.sliderTransformScale.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressCallbacks) {
                viewModel.setTransformScale(value / 100f)
            }
        }
        binding.sliderTransformWidth.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressCallbacks) {
                viewModel.setTransformWidthRatio(value / 100f)
            }
        }
        binding.sliderTransformHeight.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressCallbacks) {
                viewModel.setTransformHeightRatio(value / 100f)
            }
        }
        binding.sliderTransformAngle.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressCallbacks) {
                viewModel.setTransformRotation(value, isDelta = false)
            }
        }
        binding.sliderTransformOpacity.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressCallbacks) {
                viewModel.setTransformOpacity(value / 100f)
            }
        }

        binding.btnNudgeLeft.setOnClickListener { nudgeByStep(-fineStepPx, 0f) }
        binding.btnNudgeRight.setOnClickListener { nudgeByStep(fineStepPx, 0f) }
        binding.btnNudgeUp.setOnClickListener { nudgeByStep(0f, -fineStepPx) }
        binding.btnNudgeDown.setOnClickListener { nudgeByStep(0f, fineStepPx) }
        binding.btnNudgeStepToggle.setOnClickListener {
            fineStepPx = if (fineStepPx < 5f) 10f else 1f
            updateStepToggleLabel()
        }
        updateStepToggleLabel()

        AlignDistributePanelController.bindAlignmentSection(
            binding = binding.panelAlignment,
            viewModel = viewModel,
            isSuppressed = { suppressCallbacks }
        )

        binding.btnTransformCancel.setOnClickListener { viewModel.closeActiveToolPanel(commit = false) }
        binding.btnTransformApply.setOnClickListener { viewModel.closeActiveToolPanel(commit = true) }

        switchSubTab(alignTab = false)
    }

    private fun setupNumericFieldsAndSteppers() {
        binding.btnTransformXDec.setOnClickListener { nudgeByStep(-fineStepPx, 0f) }
        binding.btnTransformXInc.setOnClickListener { nudgeByStep(fineStepPx, 0f) }
        binding.btnTransformYDec.setOnClickListener { nudgeByStep(0f, -fineStepPx) }
        binding.btnTransformYInc.setOnClickListener { nudgeByStep(0f, fineStepPx) }

        binding.btnTransformWDec.setOnClickListener { stepSizePx(deltaW = -fineStepPx, deltaH = 0f) }
        binding.btnTransformWInc.setOnClickListener { stepSizePx(deltaW = fineStepPx, deltaH = 0f) }
        binding.btnTransformHDec.setOnClickListener { stepSizePx(deltaW = 0f, deltaH = -fineStepPx) }
        binding.btnTransformHInc.setOnClickListener { stepSizePx(deltaW = 0f, deltaH = fineStepPx) }

        bindEditCommit(binding.etTransformX) { num ->
            val (docW, _) = docDimensions(viewModel.uiState.value)
            viewModel.setTransformPositionXY(xNorm = (num / docW).coerceIn(-1.5f, 2.5f), yNorm = null)
        }
        bindEditCommit(binding.etTransformY) { num ->
            val (_, docH) = docDimensions(viewModel.uiState.value)
            viewModel.setTransformPositionXY(xNorm = null, yNorm = (num / docH).coerceIn(-1.5f, 2.5f))
        }
        bindEditCommit(binding.etTransformW) { num ->
            val (docW, docH) = docDimensions(viewModel.uiState.value)
            val maxPx = (min(docW, docH) * 4f).coerceAtLeast(100f)
            viewModel.setTransformSizePx(widthPx = num.coerceIn(8f, maxPx), heightPx = null)
        }
        bindEditCommit(binding.etTransformH) { num ->
            val (docW, docH) = docDimensions(viewModel.uiState.value)
            val maxPx = (min(docW, docH) * 4f).coerceAtLeast(100f)
            viewModel.setTransformSizePx(widthPx = null, heightPx = num.coerceIn(8f, maxPx))
        }
    }

    private fun bindEditCommit(editText: EditText, onCommitValue: (Float) -> Unit) {
        editText.setOnEditorActionListener { v, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                v.text?.toString()?.trim()?.toFloatOrNull()?.let { value ->
                    if (!suppressCallbacks) onCommitValue(value)
                }
                v.clearFocus()
                true
            } else {
                false
            }
        }
        editText.setOnFocusChangeListener { v, hasFocus ->
            if (!hasFocus && !suppressCallbacks) {
                (v as? EditText)?.text?.toString()?.trim()?.toFloatOrNull()?.let { value ->
                    onCommitValue(value)
                }
            }
        }
    }

    private fun nudgeByStep(dxPx: Float, dyPx: Float) {
        val (docW, docH) = docDimensions(viewModel.uiState.value)
        viewModel.nudgeSelectedTransformObject(dxPx / docW, dyPx / docH)
    }

    private fun stepSizePx(deltaW: Float, deltaH: Float) {
        val state = viewModel.uiState.value
        val info = state.selectedTransformInfo() ?: return
        val (docW, docH) = docDimensions(state)
        val shortSide = min(docW, docH).coerceAtLeast(1f)
        val nextW = if (deltaW != 0f) (info.widthRatio * shortSide + deltaW).coerceAtLeast(8f) else null
        val nextH = if (deltaH != 0f) (info.heightRatio * shortSide + deltaH).coerceAtLeast(8f) else null
        viewModel.setTransformSizePx(nextW, nextH)
    }

    private fun updateStepToggleLabel() {
        binding.btnNudgeStepToggle.setText(
            if (fineStepPx < 5f) R.string.transform_step_1 else R.string.transform_step_10
        )
    }

    private fun docDimensions(state: EditorUiState): Pair<Float, Float> {
        val (ow, oh) = state.outputDimensions()
        val w = (if (ow > 0) ow else state.originalWidth).coerceAtLeast(1).toFloat()
        val h = (if (oh > 0) oh else state.originalHeight).coerceAtLeast(1).toFloat()
        return w to h
    }

    private fun switchSubTab(alignTab: Boolean) {
        showingAlignTab = alignTab
        stylePill(binding.tabTransformSize, !alignTab)
        stylePill(binding.tabTransformAlign, alignTab)
        binding.sectionTransformControls.visibility = if (!alignTab) View.VISIBLE else View.GONE
        binding.panelAlignment.root.visibility = if (alignTab) View.VISIBLE else View.GONE
    }

    fun openForAction(actionId: ContextualToolActionId) {
        val alignRequested = actionId == ContextualToolActionId.MULTI_ALIGN ||
            actionId == ContextualToolActionId.MULTI_DISTRIBUTE
        switchSubTab(alignTab = alignRequested)
        when (actionId) {
            ContextualToolActionId.IMG_OPACITY -> binding.transformControlsScroll.post {
                val targetY = (binding.sliderTransformOpacity.parent as? View)?.top ?: 0
                binding.transformControlsScroll.smoothScrollTo(0, targetY)
            }
            ContextualToolActionId.IMG_RESIZE -> binding.transformControlsScroll.post {
                val targetY = (binding.sliderTransformWidth.parent as? View)?.top ?: 0
                binding.transformControlsScroll.smoothScrollTo(0, targetY)
            }
            else -> binding.transformControlsScroll.scrollTo(0, 0)
        }
    }

    fun render(state: EditorUiState) {
        val validMulti = state.validMultiSelectionIds()
        val info = state.selectedTransformInfo()

        binding.tvTransformTitle.text = when {
            validMulti.size >= 2 -> activity.getString(R.string.transform_multi_badge, validMulti.size)
            state.selectedGroup() != null -> activity.getString(
                R.string.transform_group_badge,
                state.selectedGroup()?.name.orEmpty()
            )
            else -> activity.getString(R.string.transform_title)
        }

        if (info == null) {
            binding.tvTransformEmptyHint.visibility = View.VISIBLE
            binding.transformControlsScroll.visibility = View.GONE
            return
        }

        binding.tvTransformEmptyHint.visibility = View.GONE
        binding.transformControlsScroll.visibility = View.VISIBLE

        val (docW, docH) = docDimensions(state)
        val shortSide = min(docW, docH).coerceAtLeast(1f)
        val isMulti = validMulti.size >= 2

        suppressCallbacks = true
        try {
            stylePill(binding.btnTransformAspectLock, info.aspectLocked)
            binding.btnTransformAspectLock.setText(
                if (info.aspectLocked) R.string.transform_aspect_lock else R.string.transform_free_resize
            )
            binding.btnTransformAspectLock.isEnabled = !info.isGroup && !info.transformBlocked

            val rotInfo = state.selectedRotateFlipInfo()
            stylePill(binding.btnTransformFlipH, rotInfo?.second == true)
            stylePill(binding.btnTransformFlipV, rotInfo?.third == true)
            binding.btnTransformFlipH.isEnabled = !info.transformBlocked
            binding.btnTransformFlipV.isEnabled = !info.transformBlocked
            binding.btnTransformResetAll.isEnabled = !info.transformBlocked && !info.moveBlocked

            val xPx = (info.x * docW).roundToInt()
            val yPx = (info.y * docH).roundToInt()
            val wPx = (info.widthRatio * shortSide).roundToInt()
            val hPx = (info.heightRatio * shortSide).roundToInt()
            setTextIfUnfocused(binding.etTransformX, xPx.toString())
            setTextIfUnfocused(binding.etTransformY, yPx.toString())
            setTextIfUnfocused(binding.etTransformW, wPx.toString())
            setTextIfUnfocused(binding.etTransformH, hPx.toString())

            val canMove = !info.moveBlocked
            val canTransform = !info.transformBlocked
            listOf(
                binding.etTransformX,
                binding.etTransformY,
                binding.btnTransformXDec,
                binding.btnTransformXInc,
                binding.btnTransformYDec,
                binding.btnTransformYInc,
                binding.btnNudgeLeft,
                binding.btnNudgeRight,
                binding.btnNudgeUp,
                binding.btnNudgeDown
            ).forEach { v ->
                v.isEnabled = canMove
                v.alpha = if (canMove) 1f else 0.4f
            }
            listOf(
                binding.etTransformW,
                binding.etTransformH,
                binding.btnTransformWDec,
                binding.btnTransformWInc,
                binding.btnTransformHDec,
                binding.btnTransformHInc
            ).forEach { v ->
                v.isEnabled = canTransform
                v.alpha = if (canTransform) 1f else 0.4f
            }

            val scalePct = (info.scale * 100f).roundToInt().coerceIn(20, 260)
            binding.sliderTransformScale.isEnabled = canTransform
            binding.sliderTransformScale.setSnappedValue(scalePct.toFloat())
            binding.tvTransformScaleVal.text = "${scalePct}%"

            val wPct = (info.widthRatio * 100f).roundToInt().coerceIn(6, 200)
            binding.sliderTransformWidth.isEnabled = canTransform && !info.isGroup && !isMulti
            binding.sliderTransformWidth.setSnappedValue(wPct.toFloat())
            binding.tvTransformWidthVal.text = "${wPct}%"

            val hPct = (info.heightRatio * 100f).roundToInt().coerceIn(4, 200)
            binding.sliderTransformHeight.isEnabled = canTransform && !info.isGroup && !isMulti
            binding.sliderTransformHeight.setSnappedValue(hPct.toFloat())
            binding.tvTransformHeightVal.text = "${hPct}%"

            val deg = info.rotationDegrees.coerceIn(-180f, 180f)
            binding.sliderTransformAngle.isEnabled = canTransform
            binding.sliderTransformAngle.setSnappedValue(deg)
            binding.tvTransformAngleVal.text = "${deg.roundToInt()}°"

            val opacityTargetId = validMulti.firstOrNull() ?: info.targetId
            val opacityPct = (ObjectTransformManager.getObjectOpacity(state.workingSnapshot, opacityTargetId) * 100f)
                .roundToInt().coerceIn(0, 100)
            binding.sliderTransformOpacity.isEnabled =
                isMulti || !state.workingSnapshot.getOverlayLockMode(opacityTargetId).blocksEdit()
            binding.sliderTransformOpacity.setSnappedValue(opacityPct.toFloat())
            binding.tvTransformOpacityVal.text = "${opacityPct}%"

            AlignDistributePanelController.renderAlignmentSection(
                activity = activity,
                binding = binding.panelAlignment,
                state = state
            )
        } finally {
            suppressCallbacks = false
        }
    }

    private fun setTextIfUnfocused(editText: EditText, value: String) {
        if (!editText.hasFocus() && editText.text?.toString() != value) {
            editText.setText(value)
        }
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
}
