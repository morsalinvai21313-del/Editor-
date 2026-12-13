package com.pixora.studio.editors.layers

import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.pixora.studio.R
import com.pixora.studio.databinding.PanelAlignDistributeBinding
import com.pixora.studio.databinding.PanelAlignmentBinding
import com.pixora.studio.editors.canvas.MultiObjectTransformEngine
import com.pixora.studio.editors.canvas.ObjectAlignmentAction
import com.pixora.studio.editors.EditorUiState
import com.pixora.studio.editors.EditorViewModel
import com.pixora.studio.utilities.setSnappedValue
import kotlin.math.roundToInt

class AlignDistributePanelController(
    private val activity: AppCompatActivity,
    private val binding: PanelAlignDistributeBinding,
    private val viewModel: EditorViewModel
) {

    private var suppressCallbacks = false

    fun setup() {
        bindAlignmentSection(
            binding = binding.panelAlignmentContent,
            viewModel = viewModel,
            isSuppressed = { suppressCallbacks }
        )

        binding.btnAlignDistributeCancel.setOnClickListener {
            viewModel.closeActiveToolPanel(commit = false)
        }
        binding.btnAlignDistributeApply.setOnClickListener {
            viewModel.closeActiveToolPanel(commit = true)
        }
    }

    fun render(state: EditorUiState) {
        val validMulti = state.validMultiSelectionIds()
        val topUnitsCount = if (validMulti.isNotEmpty()) {
            MultiObjectTransformEngine.resolveTopLevelUnits(state.workingSnapshot, validMulti).size
        } else if (state.selectedTransformTargetId() != null) {
            1
        } else {
            0
        }

        binding.tvAlignSelectionBadge.text = if (topUnitsCount >= 2) {
            activity.getString(R.string.align_target_selection, topUnitsCount)
        } else {
            activity.getString(R.string.align_target_canvas)
        }

        suppressCallbacks = true
        try {
            renderAlignmentSection(
                activity = activity,
                binding = binding.panelAlignmentContent,
                state = state
            )
        } finally {
            suppressCallbacks = false
        }
    }

    companion object {
        fun bindAlignmentSection(
            binding: PanelAlignmentBinding,
            viewModel: EditorViewModel,
            isSuppressed: () -> Boolean
        ) {
            binding.btnAlignCenterH.setOnClickListener { viewModel.alignSelectedObject(ObjectAlignmentAction.CENTER_HORIZONTAL) }
            binding.btnAlignCenterV.setOnClickListener { viewModel.alignSelectedObject(ObjectAlignmentAction.CENTER_VERTICAL) }
            binding.btnAlignCenterCanvas.setOnClickListener { viewModel.alignSelectedObject(ObjectAlignmentAction.CENTER_CANVAS) }
            binding.btnAlignLeft.setOnClickListener { viewModel.alignSelectedObject(ObjectAlignmentAction.ALIGN_LEFT) }
            binding.btnAlignRight.setOnClickListener { viewModel.alignSelectedObject(ObjectAlignmentAction.ALIGN_RIGHT) }
            binding.btnAlignTop.setOnClickListener { viewModel.alignSelectedObject(ObjectAlignmentAction.ALIGN_TOP) }
            binding.btnAlignBottom.setOnClickListener { viewModel.alignSelectedObject(ObjectAlignmentAction.ALIGN_BOTTOM) }

            binding.btnDistributeH.setOnClickListener { viewModel.alignSelectedObject(ObjectAlignmentAction.DISTRIBUTE_HORIZONTAL) }
            binding.btnDistributeV.setOnClickListener { viewModel.alignSelectedObject(ObjectAlignmentAction.DISTRIBUTE_VERTICAL) }
            binding.btnEqualSpaceH.setOnClickListener { viewModel.alignSelectedObject(ObjectAlignmentAction.EQUAL_SPACE_HORIZONTAL) }
            binding.btnEqualSpaceV.setOnClickListener { viewModel.alignSelectedObject(ObjectAlignmentAction.EQUAL_SPACE_VERTICAL) }

            binding.btnToggleSmartSnap.setOnClickListener { viewModel.toggleSnappingEnabled() }
            binding.btnToggleSnapObjects.setOnClickListener { viewModel.toggleSnapToObjects() }
            binding.btnToggleSnapGrid.setOnClickListener { viewModel.toggleSnapToGrid() }
            binding.btnToggleDistanceIndicators.setOnClickListener { viewModel.toggleDistanceIndicators() }
            binding.btnToggleCanvasBoundary.setOnClickListener { viewModel.toggleConstrainToCanvas() }

            binding.sliderSnapSensitivity.addOnChangeListener { _, value, fromUser ->
                if (fromUser && !isSuppressed()) {
                    binding.tvSnapSensitivityVal.text = "${value.roundToInt()} px"
                    viewModel.setSnapSensitivityPx(value)
                }
            }
        }

        fun renderAlignmentSection(
            activity: AppCompatActivity,
            binding: PanelAlignmentBinding,
            state: EditorUiState
        ) {
            val snap = state.workingSnapshot
            val selectedIds = state.validMultiSelectionIds().ifEmpty {
                setOfNotNull(state.selectedTransformTargetId())
            }
            val topUnitsCount = if (selectedIds.isNotEmpty()) {
                MultiObjectTransformEngine.resolveTopLevelUnits(snap, selectedIds).size
            } else {
                0
            }

            val canAlign = topUnitsCount >= 1
            val canDistribute = topUnitsCount >= 3

            listOf(
                binding.btnAlignCenterH,
                binding.btnAlignCenterV,
                binding.btnAlignCenterCanvas,
                binding.btnAlignLeft,
                binding.btnAlignRight,
                binding.btnAlignTop,
                binding.btnAlignBottom
            ).forEach { btn ->
                btn.isEnabled = canAlign
                btn.alpha = if (canAlign) 1f else 0.38f
            }

            listOf(
                binding.btnDistributeH,
                binding.btnDistributeV,
                binding.btnEqualSpaceH,
                binding.btnEqualSpaceV
            ).forEach { btn ->
                btn.isEnabled = canDistribute
                btn.alpha = if (canDistribute) 1f else 0.38f
            }

            val snapMasterOn = snap.snappingEnabled && snap.snapSettings.snapEnabled
            stylePill(activity, binding.btnToggleSmartSnap, snapMasterOn)
            binding.btnToggleSmartSnap.text = if (snapMasterOn) {
                activity.getString(R.string.effect_enable)
            } else {
                activity.getString(R.string.emboss_none)
            }

            stylePill(activity, binding.btnToggleSnapObjects, snap.snapSettings.snapToObjects && snapMasterOn)
            binding.btnToggleSnapObjects.isEnabled = snapMasterOn
            binding.btnToggleSnapObjects.alpha = if (snapMasterOn) 1f else 0.45f

            val snapGridOn = snap.gridSettings.snapToGrid && snapMasterOn
            stylePill(activity, binding.btnToggleSnapGrid, snapGridOn)
            binding.btnToggleSnapGrid.isEnabled = snapMasterOn
            binding.btnToggleSnapGrid.alpha = if (snapMasterOn) 1f else 0.45f

            val distOn = snap.snapSettings.showDistanceIndicators && snapMasterOn
            stylePill(activity, binding.btnToggleDistanceIndicators, distOn)
            binding.btnToggleDistanceIndicators.isEnabled = snapMasterOn
            binding.btnToggleDistanceIndicators.alpha = if (snapMasterOn) 1f else 0.45f

            val sens = snap.snapSettings.sensitivityPx.coerceIn(4f, 48f)
            binding.sliderSnapSensitivity.isEnabled = snapMasterOn
            binding.sliderSnapSensitivity.setSnappedValue(sens)
            binding.tvSnapSensitivityVal.text = "${sens.roundToInt()} px"

            stylePill(activity, binding.btnToggleCanvasBoundary, snap.constrainToCanvas)
            binding.btnToggleCanvasBoundary.text = if (snap.constrainToCanvas) {
                activity.getString(R.string.effect_enable)
            } else {
                activity.getString(R.string.emboss_none)
            }
        }

        private fun stylePill(activity: AppCompatActivity, view: TextView, active: Boolean) {
            view.setBackgroundResource(if (active) R.drawable.bg_pill_coral else R.drawable.bg_pill_dark)
            view.setTextColor(
                ContextCompat.getColor(
                    activity,
                    if (active) R.color.text_primary else R.color.text_secondary
                )
            )
        }
    }
}
