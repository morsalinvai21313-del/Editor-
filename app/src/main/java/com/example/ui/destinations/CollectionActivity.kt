package com.example.ui.destinations

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.GridLayoutManager
import com.example.R
import com.example.data.HomeCatalog
import com.example.databinding.ActivityCollectionBinding
import com.example.ui.adapters.CollectionGridAdapter
import com.example.ui.adapters.CollectionGridItem
import com.example.ui.editor.EditorActivity
import com.example.utils.InsetsHelper
import com.google.android.material.snackbar.Snackbar

class CollectionActivity : AppCompatActivity() {

    private lateinit var binding: ActivityCollectionBinding
    private lateinit var gridAdapter: CollectionGridAdapter
    private var collectionType: String = TYPE_SAMPLE_IMAGES

    private val pickMediaLauncher =
        registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
            if (uri == null) {
                Snackbar.make(binding.root, R.string.picker_cancelled, Snackbar.LENGTH_SHORT).show()
                return@registerForActivityResult
            }
            HomeCatalog.addPickedPhoto(uri.toString())
            if (collectionType == TYPE_YOUR_PHOTOS) {
                gridAdapter.submitList(loadItemsForType(collectionType))
            }
            startActivity(
                EditorActivity.createUriIntent(
                    context = this,
                    uri = uri
                )
            )
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityCollectionBinding.inflate(layoutInflater)
        setContentView(binding.root)
        InsetsHelper.applySingleRootInsets(binding.root)

        collectionType = intent.getStringExtra(EXTRA_COLLECTION_TYPE) ?: TYPE_SAMPLE_IMAGES
        binding.tvCollectionTitle.text = titleForType(collectionType)

        binding.btnBackCollection.setOnClickListener { finish() }
        binding.btnCollectionPickPhoto.setOnClickListener {
            pickMediaLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        }

        gridAdapter = CollectionGridAdapter(loadItemsForType(collectionType)) { item ->
            val uriStr = item.uriString
            if (!uriStr.isNullOrBlank()) {
                startActivity(
                    EditorActivity.createUriIntent(
                        context = this,
                        uri = Uri.parse(uriStr)
                    )
                )
            } else if (item.drawableRes != null) {
                if (collectionType == TYPE_AI_STUDIO) {
                    startActivity(
                        EditorActivity.createToolIntent(
                            context = this,
                            toolIdOrLabel = item.id,
                            previewDrawableRes = item.drawableRes
                        )
                    )
                } else {
                    startActivity(
                        EditorActivity.createDrawableIntent(
                            context = this,
                            drawableRes = item.drawableRes
                        )
                    )
                }
            } else {
                startActivity(
                    EditorActivity.createToolIntent(
                        context = this,
                        toolIdOrLabel = item.id
                    )
                )
            }
        }

        binding.rvCollectionGrid.layoutManager = GridLayoutManager(this, 2)
        binding.rvCollectionGrid.adapter = gridAdapter
    }

    private fun titleForType(type: String): String = when (type) {
        TYPE_POPULAR_TOOLS -> getString(R.string.section_popular_tools)
        TYPE_AI_STUDIO -> getString(R.string.section_ai_studio)
        TYPE_YOUR_PHOTOS -> getString(R.string.section_your_photos)
        TYPE_RECENT_PROJECTS -> getString(R.string.section_recent_projects)
        TYPE_TRENDING_TEMPLATES -> getString(R.string.section_trending_templates)
        else -> getString(R.string.section_sample_images)
    }

    private fun loadItemsForType(type: String): List<CollectionGridItem> = when (type) {
        TYPE_POPULAR_TOOLS -> HomeCatalog.getPopularTools().map {
            CollectionGridItem(it.id, getString(it.labelRes))
        }
        TYPE_AI_STUDIO -> HomeCatalog.getAiStudioItems().map {
            CollectionGridItem(it.id, getString(it.titleRes), drawableRes = it.previewRes)
        }
        TYPE_YOUR_PHOTOS -> HomeCatalog.getYourPhotos().map {
            CollectionGridItem(it.id, getString(it.titleRes), it.drawableRes, it.uriString)
        }
        TYPE_RECENT_PROJECTS -> HomeCatalog.getRecentProjects().map {
            CollectionGridItem(it.id, getString(it.titleRes), drawableRes = it.thumbRes)
        }
        TYPE_TRENDING_TEMPLATES -> HomeCatalog.getTrendingTemplates().map {
            CollectionGridItem(it.id, getString(it.titleRes), drawableRes = it.thumbRes)
        }
        else -> HomeCatalog.getSampleImages().map {
            CollectionGridItem(it.id, getString(it.titleRes), it.drawableRes, it.uriString)
        }
    }

    companion object {
        private const val EXTRA_COLLECTION_TYPE = "extra_collection_type"
        const val TYPE_POPULAR_TOOLS = "popular_tools"
        const val TYPE_AI_STUDIO = "ai_studio"
        const val TYPE_YOUR_PHOTOS = "your_photos"
        const val TYPE_SAMPLE_IMAGES = "sample_images"
        const val TYPE_RECENT_PROJECTS = "recent_projects"
        const val TYPE_TRENDING_TEMPLATES = "trending_templates"

        fun createIntent(context: Context, collectionType: String): Intent =
            Intent(context, CollectionActivity::class.java).apply {
                putExtra(EXTRA_COLLECTION_TYPE, collectionType)
            }
    }
}
