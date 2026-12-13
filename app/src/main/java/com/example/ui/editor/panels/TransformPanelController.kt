package com.example.ui.editor.panels

import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.example.R
import com.example.databinding.PanelTransformBinding
import com.example.engine.ObjectAlignmentAction
import com.example.engine.ObjectTransformManager
import com.example.model.ContextualToolActionId
import com.example.ui.editor.EditorUiState
import com.example.ui.editor.EditorViewModel
import com.example.ui.editor.setSnappedValue
import kotlin.math.roundToInt

class TransformPanelController(
    private val activity: AppCompatActivity,
    private val binding: PanelTransformBinding,
    private val viewModel: EditorViewModel
) {

    private var showingAlignTab = false
    private var suppressCallbacks = false

    fun setup() {
        binding.tabTransformSize.setOnClickListener { switchSubTab(alignTab = false) }
        binding.tabTransformAlign.setOnClickListener { switchSubTab(alignTab = true) }

        binding.btnTransformAspectLock.setOnClickListener {
            val targetId = viewModel.uiState.value.selectedTransformTargetId() ?: return@setOnClickListener
            val info = ObjectTransformManager.getTransformInfo(viewModel.uiState.value.workingSnapshot, targetId)
                ?: return@setOnClickListener
            viewModel.setTransformAspectLocked(!info.aspectLocked)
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

        binding.btnNudgeLeft.setOnClickListener { viewModel.nudgeSelectedTransformObject(-0.015f, 0f) }
        binding.btnNudgeRight.setOnClickListener { viewModel.nudgeSelectedTransformObject(0.015f, 0f) }
        binding.btnNudgeUp.setOnClickListener { viewModel.nudgeSelectedTransformObject(0f, -0.015f) }
        binding.btnNudgeDown.setOnClickListener { viewModel.nudgeSelectedTransformObject(0f, 0.015f) }

        val align = binding.panelAlignment
        align.btnAlignCenterH.setOnClickListener { viewModel.alignSelectedObject(ObjectAlignmentAction.CENTER_HORIZONTAL) }
        align.btnAlignCenterV.setOnClickListener { viewModel.alignSelectedObject(ObjectAlignmentAction.CENTER_VERTICAL) }
        align.btnAlignCenterCanvas.setOnClickListener { viewModel.alignSelectedObject(ObjectAlignmentAction.CENTER_CANVAS) }
        align.btnAlignLeft.setOnClickListener { viewModel.alignSelectedObject(ObjectAlignmentAction.ALIGN_LEFT) }
        align.btnAlignRight.setOnClickListener { viewModel.alignSelectedObject(ObjectAlignmentAction.ALIGN_RIGHT) }
        align.btnAlignTop.setOnClickListener { viewModel.alignSelectedObject(ObjectAlignmentAction.ALIGN_TOP) }
        align.btnAlignBottom.setOnClickListener { viewModel.alignSelectedObject(ObjectAlignmentAction.ALIGN_BOTTOM) }
        align.btnToggleSmartSnap.setOnClickListener { viewModel.toggleSnappingEnabled() }
        align.btnToggleCanvasBoundary.setOnClickListener { viewModel.toggleConstrainToCanvas() }

        binding.btnTransformCancel.setOnClickListener { viewModel.closeActiveToolPanel(commit = false) }
        binding.btnTransformApply.setOnClickListener { viewModel.closeActiveToolPanel(commit = true) }

        switchSubTab(alignTab = false)
    }

    private fun switchSubTab(alignTab: Boolean) {
        showingAlignTab = alignTab
        stylePill(binding.tabTransformSize, !alignTab)
        stylePill(binding.tabTransformAlign, alignTab)
        binding.sectionTransformControls.visibility = if (!alignTab) View.VISIBLE else View.GONE
        binding.panelAlignment.root.visibility = if (alignTab) View.VISIBLE else View.GONE
    }

    fun openForAction(actionId: ContextualToolActionId) {
        switchSubTab(alignTab = false)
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
        val targetId = state.selectedTransformTargetId()
        val info = ObjectTransformManager.getTransformInfo(
            state.workingSnapshot,
            targetId,
            state.originalWidth.coerceAtLeast(1),
            state.originalHeight.coerceAtLeast(1)
        )

        if (info == null) {
            binding.tvTransformEmptyHint.visibility = View.VISIBLE
            binding.transformControlsScroll.visibility = View.GONE
            return
        }

        binding.tvTransformEmptyHint.visibility = View.GONE
        binding.transformControlsScroll.visibility = View.VISIBLE

        suppressCallbacks = true
        try {
            stylePill(binding.btnTransformAspectLock, info.aspectLocked)
            binding.btnTransformAspectLock.setText(
                if (info.aspectLocked) R.string.transform_aspect_lock else R.string.transform_free_resize
            )
            binding.btnTransformAspectLock.isEnabled = !info.isGroup && !info.transformBlocked

            val scalePct = (info.scale * 100f).roundToInt().coerceIn(20, 260)
            binding.sliderTransformScale.isEnabled = !info.transformBlocked
            binding.sliderTransformScale.setSnappedValue(scalePct.toFloat())
            binding.tvTransformScaleVal.text = "${scalePct}%"

            val wPct = (info.widthRatio * 100f).roundToInt().coerceIn(6, 200)
            binding.sliderTransformWidth.isEnabled = !info.transformBlocked && !info.isGroup
            binding.sliderTransformWidth.setSnappedValue(wPct.toFloat())
            binding.tvTransformWidthVal.text = "${wPct}%"

            val hPct = (info.heightRatio * 100f).roundToInt().coerceIn(4, 200)
            binding.sliderTransformHeight.isEnabled = !info.transformBlocked && !info.isGroup
            binding.sliderTransformHeight.setSnappedValue(hPct.toFloat())
            binding.tvTransformHeightVal.text = "${hPct}%"

            val deg = info.rotationDegrees.coerceIn(-180f, 180f)
            binding.sliderTransformAngle.isEnabled = !info.transformBlocked
            binding.sliderTransformAngle.setSnappedValue(deg)
            binding.tvTransformAngleVal.text = "${deg.roundToInt()}°"

            val opacityPct = (ObjectTransformManager.getObjectOpacity(state.workingSnapshot, targetId) * 100f)
                .roundToInt().coerceIn(0, 100)
            binding.sliderTransformOpacity.isEnabled = !state.workingSnapshot.getOverlayLockMode(targetId).blocksEdit()
            binding.sliderTransformOpacity.setSnappedValue(opacityPct.toFloat())
            binding.tvTransformOpacityVal.text = "${opacityPct}%"

            stylePill(binding.panelAlignment.btnToggleSmartSnap, state.workingSnapshot.snappingEnabled)
            binding.panelAlignment.btnToggleSmartSnap.text = if (state.workingSnapshot.snappingEnabled) {
                activity.getString(R.string.effect_enable)
            } else {
                activity.getString(R.string.emboss_none)
            }

            stylePill(binding.panelAlignment.btnToggleCanvasBoundary, state.workingSnapshot.constrainToCanvas)
            binding.panelAlignment.btnToggleCanvasBoundary.text = if (state.workingSnapshot.constrainToCanvas) {
                activity.getString(R.string.effect_enable)
            } else {
                activity.getString(R.string.emboss_none)
            }
        } finally {
            suppressCallbacks = false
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
