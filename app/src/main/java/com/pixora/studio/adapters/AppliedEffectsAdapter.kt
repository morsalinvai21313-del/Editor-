package com.pixora.studio.adapters

import android.content.Context
import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.pixora.studio.R
import com.pixora.studio.databinding.ItemAppliedEffectBinding
import com.pixora.studio.models.AppliedEffectNode
import com.pixora.studio.models.EditorLayerItem
import com.pixora.studio.models.EditorSnapshot

class AppliedEffectsAdapter(
    private val onSelectEdit: (String) -> Unit,
    private val onToggleEnabled: (String) -> Unit,
    private val onMoveOrder: (nodeId: String, moveUp: Boolean) -> Unit,
    private val onDuplicate: (String) -> Unit,
    private val onDelete: (String) -> Unit
) : RecyclerView.Adapter<AppliedEffectsAdapter.ViewHolder>() {

    private var nodes: List<AppliedEffectNode> = emptyList()
    private var snapshot: EditorSnapshot = EditorSnapshot()
    private var activeNodeId: String? = null

    fun submitStack(
        newNodes: List<AppliedEffectNode>,
        newSnapshot: EditorSnapshot,
        newActiveNodeId: String?
    ) {
        nodes = newNodes
        snapshot = newSnapshot
        activeNodeId = newActiveNodeId
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemAppliedEffectBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(nodes[position], position)
    }

    override fun getItemCount(): Int = nodes.size

    inner class ViewHolder(
        private val binding: ItemAppliedEffectBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(node: AppliedEffectNode, position: Int) {
            val ctx = binding.root.context
            val isActive = node.id == activeNodeId
            val dp = ctx.resources.displayMetrics.density

            binding.cardAppliedFx.strokeWidth = if (isActive) (2f * dp).toInt() else (1f * dp).toInt()
            binding.cardAppliedFx.strokeColor = ContextCompat.getColor(
                ctx,
                if (isActive) R.color.accent_coral else R.color.border_hairline
            )

            binding.tvAppliedFxName.setText(node.type.labelRes)
            binding.tvAppliedFxName.alpha = if (node.enabled) 1f else 0.5f

            val targetLabel = resolveTargetName(ctx, snapshot, node.targetLayerId)
            val blendLabel = ctx.getString(node.blendMode.labelRes)
            val maskSuffix = if (node.mask.hasActiveMask()) " • ${ctx.getString(R.string.fx_tab_mask)}" else ""
            binding.tvAppliedFxMeta.text = "$targetLabel • $blendLabel$maskSuffix"

            binding.btnAppliedFxToggle.setImageResource(
                if (node.enabled) R.drawable.ic_visibility else R.drawable.ic_visibility_off
            )
            binding.btnAppliedFxToggle.imageTintList = ColorStateList.valueOf(
                ContextCompat.getColor(
                    ctx,
                    if (node.enabled) R.color.accent_coral else R.color.text_muted
                )
            )

            val canUp = position > 0
            val canDown = position < nodes.lastIndex
            binding.btnAppliedFxUp.isEnabled = canUp
            binding.btnAppliedFxUp.alpha = if (canUp) 1f else 0.3f
            binding.btnAppliedFxDown.isEnabled = canDown
            binding.btnAppliedFxDown.alpha = if (canDown) 1f else 0.3f

            binding.cardAppliedFx.setOnClickListener { onSelectEdit(node.id) }
            binding.btnAppliedFxToggle.setOnClickListener { onToggleEnabled(node.id) }
            binding.btnAppliedFxUp.setOnClickListener { onMoveOrder(node.id, true) }
            binding.btnAppliedFxDown.setOnClickListener { onMoveOrder(node.id, false) }
            binding.btnAppliedFxDup.setOnClickListener { onDuplicate(node.id) }
            binding.btnAppliedFxDelete.setOnClickListener { onDelete(node.id) }
        }
    }

    companion object {
        fun resolveTargetName(ctx: Context, snap: EditorSnapshot, targetLayerId: String?): String {
            if (targetLayerId.isNullOrBlank()) {
                return ctx.getString(R.string.fx_target_none)
            }
            snap.findTextLayer(targetLayerId)?.let { return it.customName ?: it.text }
            snap.findShapeLayer(targetLayerId)?.let { return it.customName ?: ctx.getString(it.type.labelRes) }
            snap.findStickerLayer(targetLayerId)?.let {
                return it.customName?.takeIf { n -> n.isNotBlank() }
                    ?: if (it.labelRes != 0) ctx.getString(it.labelRes) else "Sticker"
            }
            snap.findImageOverlay(targetLayerId)?.let { return it.customName ?: "Image Layer" }
            snap.findMergedLayer(targetLayerId)?.let { return it.customName }
            snap.findGroup(targetLayerId)?.let { return it.name }
            return ctx.getString(R.string.fx_target_none)
        }
    }
}
