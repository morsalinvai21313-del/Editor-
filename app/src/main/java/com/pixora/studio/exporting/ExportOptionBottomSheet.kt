package com.pixora.studio.exporting

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import com.pixora.studio.R
import com.pixora.studio.databinding.SheetExportOptionBinding
import com.google.android.material.bottomsheet.BottomSheetDialogFragment

class ExportOptionBottomSheet : BottomSheetDialogFragment() {

    interface Listener {
        fun onChooseSaveAsProject()
        fun onChooseSaveToGallery()
    }

    private var _binding: SheetExportOptionBinding? = null
    private val binding get() = _binding!!

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = SheetExportOptionBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        com.pixora.studio.utilities.InsetsHelper.applyBottomSheetInsets(binding.root)
        val projectName = arguments?.getString(ARG_PROJECT_NAME).orEmpty()
        val width = arguments?.getInt(ARG_WIDTH, 1080) ?: 1080
        val height = arguments?.getInt(ARG_HEIGHT, 1080) ?: 1080
        if (projectName.isNotBlank()) {
            binding.tvExportChoiceSubtitle.text = getString(
                R.string.export_choice_subtitle_with_doc,
                projectName,
                width,
                height
            )
        }

        binding.cardExportSaveProject.setOnClickListener {
            dismiss()
            (activity as? Listener)?.onChooseSaveAsProject()
        }
        binding.cardExportSaveGallery.setOnClickListener {
            dismiss()
            (activity as? Listener)?.onChooseSaveToGallery()
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        const val TAG = "ExportOptionBottomSheet"
        private const val ARG_PROJECT_NAME = "arg_project_name"
        private const val ARG_WIDTH = "arg_width"
        private const val ARG_HEIGHT = "arg_height"

        fun newInstance(projectName: String, width: Int, height: Int): ExportOptionBottomSheet {
            return ExportOptionBottomSheet().apply {
                arguments = Bundle().apply {
                    putString(ARG_PROJECT_NAME, projectName)
                    putInt(ARG_WIDTH, width)
                    putInt(ARG_HEIGHT, height)
                }
            }
        }
    }
}
