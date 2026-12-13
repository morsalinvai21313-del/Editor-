package com.pixora.studio.activities.tabs

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.GridLayoutManager
import com.pixora.studio.R
import com.pixora.studio.managers.HomeCatalog
import com.pixora.studio.databinding.FragmentToolsTabBinding
import com.pixora.studio.adapters.AiStudioAdapter
import com.pixora.studio.adapters.QuickActionAdapter
import com.pixora.studio.activities.EditorActivity

class ToolsTabFragment : Fragment() {

    private var _binding: FragmentToolsTabBinding? = null
    private val binding get() = _binding!!

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentToolsTabBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        binding.rvToolsAiStudio.layoutManager = GridLayoutManager(requireContext(), 2)
        binding.rvToolsAiStudio.adapter = AiStudioAdapter(HomeCatalog.getAiStudioItems()) { aiItem ->
            startActivity(
                EditorActivity.createToolIntent(
                    context = requireContext(),
                    toolIdOrLabel = aiItem.id,
                    previewDrawableRes = aiItem.previewRes
                )
            )
        }

        binding.rvToolsQuickGrid.layoutManager = GridLayoutManager(requireContext(), 4)
        binding.rvToolsQuickGrid.adapter = QuickActionAdapter(HomeCatalog.getQuickActions()) { qa ->
            startActivity(
                EditorActivity.createToolIntent(
                    context = requireContext(),
                    toolIdOrLabel = qa.id
                )
            )
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
