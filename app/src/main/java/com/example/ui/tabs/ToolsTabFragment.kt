package com.example.ui.tabs

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.GridLayoutManager
import com.example.R
import com.example.data.HomeCatalog
import com.example.databinding.FragmentToolsTabBinding
import com.example.ui.adapters.AiStudioAdapter
import com.example.ui.adapters.QuickActionAdapter
import com.example.ui.editor.EditorActivity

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
