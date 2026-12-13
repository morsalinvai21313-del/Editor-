package com.pixora.studio.activities

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import coil.load
import com.pixora.studio.R
import com.pixora.studio.managers.HomeCatalog
import com.pixora.studio.databinding.ActivityEditorDestinationBinding
import com.pixora.studio.utilities.InsetsHelper
import com.google.android.material.snackbar.Snackbar

class EditorDestinationActivity : AppCompatActivity() {

    private lateinit var binding: ActivityEditorDestinationBinding

    private val pickMediaLauncher =
        registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
            if (uri == null) {
                Snackbar.make(binding.root, R.string.picker_cancelled, Snackbar.LENGTH_SHORT).show()
                return@registerForActivityResult
            }
            if (isUriReadable(uri)) {
                try {
                    contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: SecurityException) {
                    // Photo Picker grants temporary read access automatically.
                }
                HomeCatalog.addPickedPhoto(uri.toString())
                renderPickedUri(uri)
            } else {
                Snackbar.make(binding.root, R.string.picker_error, Snackbar.LENGTH_SHORT).show()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityEditorDestinationBinding.inflate(layoutInflater)
        setContentView(binding.root)
        InsetsHelper.applySingleRootInsets(binding.root)

        binding.btnBack.setOnClickListener { finish() }
        binding.btnChangePhoto.setOnClickListener {
            pickMediaLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        }

        val title = intent.getStringExtra(EXTRA_TITLE) ?: getString(R.string.editor_dest_title_default)
        val sourceLabel = intent.getStringExtra(EXTRA_SOURCE_LABEL) ?: getString(R.string.phase_badge_editor)
        val drawableRes = intent.getIntExtra(EXTRA_DRAWABLE_RES, 0)
        val pickedUri = intent.data ?: intent.getStringExtra(EXTRA_URI_STRING)?.let(Uri::parse)

        binding.tvDestinationTitle.text = title
        binding.tvSourceBadge.text = sourceLabel

        when {
            pickedUri != null -> renderPickedUri(pickedUri)
            drawableRes != 0 -> {
                binding.emptyCanvasHint.visibility = View.GONE
                binding.ivSelectedPreview.visibility = View.VISIBLE
                binding.ivSelectedPreview.setImageResource(drawableRes)
                binding.tvDestSummary.text = getString(R.string.dest_summary_format, title, sourceLabel)
            }
            else -> {
                binding.ivSelectedPreview.visibility = View.GONE
                binding.emptyCanvasHint.visibility = View.VISIBLE
                binding.tvEmptyToolPrompt.text = title
                binding.tvDestSummary.text = getString(R.string.dest_summary_format, title, sourceLabel)
            }
        }
    }

    private fun renderPickedUri(uri: Uri) {
        binding.emptyCanvasHint.visibility = View.GONE
        binding.ivSelectedPreview.visibility = View.VISIBLE
        binding.ivSelectedPreview.load(uri) {
            crossfade(true)
        }
        binding.tvDestSummary.text = getString(R.string.source_device_photo)
    }

    private fun isUriReadable(uri: Uri): Boolean = try {
        contentResolver.openInputStream(uri)?.use { true } ?: false
    } catch (_: Exception) {
        false
    }

    companion object {
        private const val EXTRA_TITLE = "extra_title"
        private const val EXTRA_SOURCE_LABEL = "extra_source_label"
        private const val EXTRA_DRAWABLE_RES = "extra_drawable_res"
        private const val EXTRA_URI_STRING = "extra_uri_string"

        fun createUriIntent(
            context: Context,
            uri: Uri,
            title: String,
            sourceLabel: String
        ): Intent = Intent(context, EditorDestinationActivity::class.java).apply {
            data = uri
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            putExtra(EXTRA_URI_STRING, uri.toString())
            putExtra(EXTRA_TITLE, title)
            putExtra(EXTRA_SOURCE_LABEL, sourceLabel)
        }

        fun createDrawableIntent(
            context: Context,
            title: String,
            sourceLabel: String,
            drawableRes: Int
        ): Intent = Intent(context, EditorDestinationActivity::class.java).apply {
            putExtra(EXTRA_TITLE, title)
            putExtra(EXTRA_SOURCE_LABEL, sourceLabel)
            putExtra(EXTRA_DRAWABLE_RES, drawableRes)
        }

        fun createToolIntent(
            context: Context,
            toolTitle: String,
            sourceLabel: String,
            previewDrawableRes: Int = 0
        ): Intent = Intent(context, EditorDestinationActivity::class.java).apply {
            putExtra(EXTRA_TITLE, toolTitle)
            putExtra(EXTRA_SOURCE_LABEL, sourceLabel)
            putExtra(EXTRA_DRAWABLE_RES, previewDrawableRes)
        }
    }
}
