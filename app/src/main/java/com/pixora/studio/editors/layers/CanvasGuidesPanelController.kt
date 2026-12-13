package com.pixora.studio.editors.layers

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.pixora.studio.R
import com.pixora.studio.databinding.PanelCanvasGuidesBinding
import com.pixora.studio.models.GuideOrientation
import com.pixora.studio.editors.EditorUiState
import com.pixora.studio.editors.EditorViewModel
import com.pixora.studio.utilities.setSnappedValue
import kotlin.math.roundToInt

class CanvasGuidesPanelController(
    private val activity: AppCompatActivity,
    private val binding: PanelCanvasGuidesBinding,
    private val viewModel: EditorViewModel
) {

    private var suppressCallbacks = false

    fun setup() {
        binding.btnToggleRulers.setOnClickListener { viewModel.toggleRulers() }
        binding.btnToggleGuides.setOnClickListener { viewModel.toggleGuides() }
        binding.btnToggleLockGuides.setOnClickListener { viewModel.toggleLockGuides() }
        binding.btnToggleSnapGuides.setOnClickListener { viewModel.toggleSnapToGuides() }

        binding.btnToggleGrid.setOnClickListener { viewModel.toggleGrid() }
        binding.btnToggleGridSnap.setOnClickListener { viewModel.toggleSnapToGrid() }
        binding.btnToggleSmartSnapGuides.setOnClickListener { viewModel.toggleSnappingEnabled() }

        binding.sliderGridSpacing.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressCallbacks) {
                binding.tvGridSpacingVal.text = "${value.roundToInt()} px"
                viewModel.setGridSpacingPx(value)
            }
        }

        binding.sliderGuideSnapSensitivity.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !suppressCallbacks) {
                binding.tvGuideSnapSensitivityVal.text = "${value.roundToInt()} px"
                viewModel.setSnapSensitivityPx(value)
            }
        }

        binding.btnAddHGuide.setOnClickListener {
            viewModel.addGuide(GuideOrientation.HORIZONTAL, 0.5f)
        }
        binding.btnAddVGuide.setOnClickListener {
            viewModel.addGuide(GuideOrientation.VERTICAL, 0.5f)
        }
        binding.btnAddCenterGuides.setOnClickListener {
            viewModel.addCenterGuides()
        }
        binding.btnClearGuides.setOnClickListener {
            viewModel.clearAllGuides()
        }

        binding.btnGuidesCancel.setOnClickListener { viewModel.closeActiveToolPanel(commit = false) }
        binding.btnGuidesApply.setOnClickListener { viewModel.closeActiveToolPanel(commit = true) }
    }

    fun render(state: EditorUiState) {
        val snap = state.workingSnapshot
        val rulers = snap.rulerSettings
        val grid = snap.gridSettings
        val snapCfg = snap.snapSettings
        val guides = snap.guides

        val (docW, docH) = state.outputDimensions().let { (w, h) ->
            w.coerceAtLeast(1) to h.coerceAtLeast(1)
        }

        binding.tvGuidesCountBadge.text = activity.getString(R.string.guides_count_format, guides.size)

        suppressCallbacks = true
        try {
            stylePill(binding.btnToggleRulers, rulers.showRulers)
            stylePill(binding.btnToggleGuides, rulers.showGuides)
            stylePill(binding.btnToggleLockGuides, rulers.lockGuides)
            stylePill(binding.btnToggleSnapGuides, rulers.snapToGuides && snap.snappingEnabled && snapCfg.snapEnabled)

            stylePill(binding.btnToggleGrid, grid.showGrid)
            stylePill(binding.btnToggleGridSnap, grid.snapToGrid && snap.snappingEnabled && snapCfg.snapEnabled)
            stylePill(binding.btnToggleSmartSnapGuides, snap.snappingEnabled && snapCfg.snapEnabled)

            val spacing = grid.gridSpacingPx.coerceIn(16f, 256f)
            val snappedSpacing = (spacing / 4f).roundToInt() * 4f
            binding.sliderGridSpacing.setSnappedValue(snappedSpacing.coerceIn(16f, 256f))
            binding.tvGridSpacingVal.text = "${spacing.roundToInt()} px"

            val sens = snapCfg.sensitivityPx.coerceIn(4f, 48f)
            binding.sliderGuideSnapSensitivity.setSnappedValue(sens)
            binding.tvGuideSnapSensitivityVal.text = "${sens.roundToInt()} px"

            binding.btnClearGuides.isEnabled = guides.isNotEmpty()
            binding.btnClearGuides.alpha = if (guides.isNotEmpty()) 1f else 0.4f

            binding.tvGuidesEmptyHint.visibility = if (guides.isEmpty()) View.VISIBLE else View.GONE
            renderGuideRows(guides, docW, docH)
        } finally {
            suppressCallbacks = false
        }
    }

    private fun renderGuideRows(
        guides: List<com.pixora.studio.models.CanvasGuide>,
        docW: Int,
        docH: Int
    ) {
        val container = binding.layoutGuidesListContainer
        container.removeAllViews()
        if (guides.isEmpty()) {
            container.visibility = View.GONE
            return
        }
        container.visibility = View.VISIBLE
        val dp = activity.resources.displayMetrics.density

        guides.forEach { g ->
            val posPx = if (g.orientation == GuideOrientation.VERTICAL) {
                (g.clampedPosition * docW).roundToInt()
            } else {
                (g.clampedPosition * docH).roundToInt()
            }
            val axisLabel = if (g.orientation == GuideOrientation.VERTICAL) "V" else "H"
            val centerTag = if (g.isCenterGuide) " • Center" else ""

            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.bg_pill_dark)
                setPadding((10 * dp).toInt(), (4 * dp).toInt(), (8 * dp).toInt(), (4 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = (6 * dp).toInt()
                }
            }

            val tvLabel = TextView(activity).apply {
                text = "$axisLabel • ${posPx}px$centerTag"
                textSize = 11.5f
                setTextColor(ContextCompat.getColor(activity, R.color.text_primary))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            val btnLock = TextView(activity).apply {
                text = activity.getString(R.string.guides_lock)
                textSize = 10.5f
                gravity = Gravity.CENTER
                minHeight = (36 * dp).toInt()
                setPadding((10 * dp).toInt(), 0, (10 * dp).toInt(), 0)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    (32 * dp).toInt()
                ).apply {
                    marginEnd = (6 * dp).toInt()
                }
                stylePill(this, g.isLocked)
                setOnClickListener { viewModel.toggleGuideLock(g.id) }
            }

            val btnDelete = TextView(activity).apply {
                text = activity.getString(R.string.tool_ctx_delete)
                textSize = 10.5f
                gravity = Gravity.CENTER
                setTextColor(ContextCompat.getColor(activity, R.color.accent_coral))
                setBackgroundResource(R.drawable.bg_pill_dark)
                setPadding((10 * dp).toInt(), 0, (10 * dp).toInt(), 0)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    (32 * dp).toInt()
                )
                setOnClickListener { viewModel.deleteGuide(g.id) }
            }

            row.addView(tvLabel)
            row.addView(btnLock)
            row.addView(btnDelete)
            container.addView(row)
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
