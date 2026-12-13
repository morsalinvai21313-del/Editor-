package com.pixora.studio.activities

import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.viewpager2.widget.ViewPager2
import com.pixora.studio.managers.HomeCatalog
import com.pixora.studio.databinding.ActivityMainBinding
import com.pixora.studio.managers.EditorSessionManager
import com.pixora.studio.storage.PixoraProjectRepository
import com.pixora.studio.storage.ProjectRecoveryManager
import com.pixora.studio.storage.RecoverableDraftSummary
import com.pixora.studio.models.PixoraProjectConfig
import com.pixora.studio.adapters.AiStudioAdapter
import com.pixora.studio.adapters.HeroBannerAdapter
import com.pixora.studio.adapters.PhotoStripAdapter
import com.pixora.studio.adapters.ProjectCardAdapter
import com.pixora.studio.adapters.QuickActionAdapter
import com.pixora.studio.adapters.TemplateAdapter
import com.pixora.studio.adapters.ToolAdapter
import com.pixora.studio.dialogs.ProjectEntryBottomSheet
import com.pixora.studio.activities.tabs.ProfileTabFragment
import com.pixora.studio.activities.tabs.ProjectsTabFragment
import com.pixora.studio.activities.tabs.ToolsTabFragment
import com.pixora.studio.utilities.InsetsHelper
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import com.pixora.studio.R

class MainActivity : AppCompatActivity(), ProjectEntryBottomSheet.Listener {

    private lateinit var binding: ActivityMainBinding
    private lateinit var yourPhotosAdapter: PhotoStripAdapter
    private var activeTab: Tab = Tab.HOME

    private enum class Tab { HOME, PROJECTS, TOOLS, PROFILE }

    private val photoPickerLauncher =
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
                yourPhotosAdapter.submitList(HomeCatalog.getYourPhotos())
                startActivity(
                    EditorActivity.createUriIntent(
                        context = this,
                        uri = uri
                    )
                )
            } else {
                Snackbar.make(binding.root, R.string.picker_error, Snackbar.LENGTH_SHORT).show()
            }
        }

    private val importProjectLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri == null) {
                Snackbar.make(binding.root, R.string.picker_cancelled, Snackbar.LENGTH_SHORT).show()
                return@registerForActivityResult
            }
            lifecycleScope.launch {
                val loaded = PixoraProjectRepository.loadProjectWithReportFromUri(this@MainActivity, uri)
                loaded.onSuccess { report ->
                    EditorSessionManager.setPendingProjectLaunch(report.document, report.warnings)
                    startActivity(EditorActivity.createPendingProjectIntent(this@MainActivity))
                }.onFailure { err ->
                    val detail = err.message?.takeIf { it.isNotBlank() } ?: "Unsupported or corrupted project file"
                    MaterialAlertDialogBuilder(this@MainActivity)
                        .setTitle(R.string.project_import_error_title)
                        .setMessage(getString(R.string.project_import_failed, detail))
                        .setPositiveButton(R.string.dialog_ok, null)
                        .show()
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        InsetsHelper.applyEdgeToEdgePadding(
            topTarget = binding.headerContainer,
            bottomTarget = binding.bottomNavContainer,
            horizontalTargets = listOf(binding.homeScrollView)
        )
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(binding.secondaryTabContainer) { view, insets ->
            val bars = insets.getInsets(
                androidx.core.view.WindowInsetsCompat.Type.systemBars() or
                    androidx.core.view.WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(bars.left, bars.top, bars.right, view.paddingBottom)
            insets
        }

        setupHeader()
        setupHeroBanner()
        setupPrimaryAction()
        setupQuickActions()
        setupPopularTools()
        setupAiStudio()
        setupImageCollections()
        setupBottomNavigation()
        setupBackNavigation()

        if (savedInstanceState != null) {
            val savedOrdinal = savedInstanceState.getInt(STATE_ACTIVE_TAB, Tab.HOME.ordinal)
            val restoredTab = Tab.entries.getOrElse(savedOrdinal) { Tab.HOME }
            selectTab(restoredTab)
        } else {
            checkRecoverableDraft()
        }
    }

    private fun checkRecoverableDraft() {
        lifecycleScope.launch {
            val summary: RecoverableDraftSummary =
                com.pixora.studio.managers.AppStartupWarmup.getRecoverableDraftSummary(this@MainActivity) ?: return@launch
            if (isFinishing || isDestroyed) return@launch
            val formattedTime = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                .format(Date(summary.savedAtMillis))
            MaterialAlertDialogBuilder(this@MainActivity)
                .setTitle(R.string.recovery_dialog_title)
                .setMessage(
                    getString(
                        R.string.recovery_dialog_message,
                        summary.projectName,
                        summary.canvasWidth,
                        summary.canvasHeight,
                        summary.layerCount,
                        formattedTime
                    )
                )
                .setCancelable(false)
                .setPositiveButton(R.string.recovery_action_restore) { _, _ ->
                    lifecycleScope.launch {
                        val res = ProjectRecoveryManager.loadRecoverableDraft(this@MainActivity)
                        res.onSuccess { report ->
                            EditorSessionManager.setPendingProjectLaunch(report.document, report.warnings)
                            startActivity(EditorActivity.createPendingProjectIntent(this@MainActivity))
                        }.onFailure { err ->
                            Snackbar.make(
                                binding.root,
                                getString(R.string.project_import_failed, err.message ?: "Draft corrupted"),
                                Snackbar.LENGTH_LONG
                            ).show()
                            ProjectRecoveryManager.clearDraft(this@MainActivity)
                        }
                    }
                }
                .setNegativeButton(R.string.recovery_action_discard) { _, _ ->
                    ProjectRecoveryManager.clearDraft(this@MainActivity)
                }
                .show()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_ACTIVE_TAB, activeTab.ordinal)
    }

    fun launchImagePicker() {
        photoPickerLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
        )
    }

    fun openProjectEntrySheet(startInSetup: Boolean = false) {
        if (supportFragmentManager.findFragmentByTag(ProjectEntryBottomSheet.TAG) != null) return
        ProjectEntryBottomSheet.newInstance(startInSetup = startInSetup)
            .show(supportFragmentManager, ProjectEntryBottomSheet.TAG)
    }

    fun launchProjectImporter() {
        importProjectLauncher.launch(arrayOf("*/*"))
    }

    override fun onCreateBlankProject(config: PixoraProjectConfig) {
        startActivity(EditorActivity.createBlankProjectIntent(this, config))
    }

    override fun onImportPixoraProject() {
        launchProjectImporter()
    }

    override fun onOpenGalleryPhoto() {
        launchImagePicker()
    }

    private fun setupHeader() {
        binding.btnPro.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.pro_dialog_title)
                .setMessage(R.string.pro_dialog_body)
                .setPositiveButton(R.string.dialog_ok, null)
                .show()
        }

        binding.btnNotifications.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.notifications_title)
                .setMessage(R.string.notifications_empty)
                .setPositiveButton(R.string.dialog_ok, null)
                .show()
        }

        binding.btnSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
    }

    private fun setupHeroBanner() {
        val slides = HomeCatalog.getHeroSlides()
        val adapter = HeroBannerAdapter(
            slides = slides,
            onSlideClick = { slide ->
                startActivity(
                    EditorActivity.createDrawableIntent(
                        context = this,
                        drawableRes = slide.imageRes
                    )
                )
            },
            onQuickEditClick = { _ -> launchImagePicker() }
        )
        binding.heroViewPager.adapter = adapter
        renderHeroIndicators(slides.size, 0)
        binding.heroViewPager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                renderHeroIndicators(slides.size, position)
            }
        })
    }

    private fun renderHeroIndicators(count: Int, selectedIndex: Int) {
        binding.heroIndicatorContainer.removeAllViews()
        val spacing = resources.getDimensionPixelSize(R.dimen.space_xs)
        for (i in 0 until count) {
            val dot = ImageView(this).apply {
                setImageResource(
                    if (i == selectedIndex) R.drawable.dot_indicator_active
                    else R.drawable.dot_indicator_inactive
                )
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginStart = spacing
                    marginEnd = spacing
                }
            }
            binding.heroIndicatorContainer.addView(dot)
        }
    }

    private fun setupPrimaryAction() {
        binding.btnStartEditing.setOnClickListener {
            openProjectEntrySheet(startInSetup = true)
        }
    }

    private fun setupQuickActions() {
        binding.rvQuickActions.layoutManager = GridLayoutManager(this, 4)
        binding.rvQuickActions.adapter = QuickActionAdapter(HomeCatalog.getQuickActions()) { item ->
            startActivity(
                EditorActivity.createToolIntent(
                    context = this,
                    toolIdOrLabel = item.id
                )
            )
        }
    }

    private fun setupPopularTools() {
        binding.headerPopularTools.tvSectionTitle.setText(R.string.section_popular_tools)
        binding.headerPopularTools.btnSeeAll.setOnClickListener {
            startActivity(CollectionActivity.createIntent(this, CollectionActivity.TYPE_POPULAR_TOOLS))
        }
        binding.rvPopularTools.layoutManager =
            LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        binding.rvPopularTools.adapter = ToolAdapter(HomeCatalog.getPopularTools()) { tool ->
            startActivity(
                EditorActivity.createToolIntent(
                    context = this,
                    toolIdOrLabel = tool.id
                )
            )
        }
    }

    private fun setupAiStudio() {
        binding.headerAiStudio.tvSectionTitle.setText(R.string.section_ai_studio)
        binding.headerAiStudio.btnSeeAll.setOnClickListener {
            startActivity(CollectionActivity.createIntent(this, CollectionActivity.TYPE_AI_STUDIO))
        }
        binding.rvAiStudio.layoutManager =
            LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        binding.rvAiStudio.adapter = AiStudioAdapter(HomeCatalog.getAiStudioItems()) { aiItem ->
            startActivity(
                EditorActivity.createToolIntent(
                    context = this,
                    toolIdOrLabel = aiItem.id,
                    previewDrawableRes = aiItem.previewRes
                )
            )
        }
    }

    private fun setupImageCollections() {
        // Your Photos
        binding.headerYourPhotos.tvSectionTitle.setText(R.string.section_your_photos)
        binding.headerYourPhotos.btnSeeAll.setOnClickListener {
            startActivity(CollectionActivity.createIntent(this, CollectionActivity.TYPE_YOUR_PHOTOS))
        }
        yourPhotosAdapter = PhotoStripAdapter(HomeCatalog.getYourPhotos()) { photo ->
            openPhotoItem(photo.titleRes, photo.drawableRes, photo.uriString, R.string.section_your_photos)
        }
        binding.rvYourPhotos.layoutManager =
            LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        binding.rvYourPhotos.adapter = yourPhotosAdapter

        // Sample Images
        binding.headerSampleImages.tvSectionTitle.setText(R.string.section_sample_images)
        binding.headerSampleImages.btnSeeAll.setOnClickListener {
            startActivity(CollectionActivity.createIntent(this, CollectionActivity.TYPE_SAMPLE_IMAGES))
        }
        binding.rvSampleImages.layoutManager =
            LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        binding.rvSampleImages.adapter = PhotoStripAdapter(HomeCatalog.getSampleImages()) { photo ->
            openPhotoItem(photo.titleRes, photo.drawableRes, photo.uriString, R.string.section_sample_images)
        }

        // Recent Projects
        binding.headerRecentProjects.tvSectionTitle.setText(R.string.section_recent_projects)
        binding.headerRecentProjects.btnSeeAll.setOnClickListener {
            startActivity(CollectionActivity.createIntent(this, CollectionActivity.TYPE_RECENT_PROJECTS))
        }
        binding.rvRecentProjects.layoutManager =
            LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        binding.rvRecentProjects.adapter = ProjectCardAdapter(HomeCatalog.getRecentProjects()) { project ->
            startActivity(
                EditorActivity.createDrawableIntent(
                    context = this,
                    drawableRes = project.thumbRes
                )
            )
        }

        // Trending Templates
        binding.headerTrendingTemplates.tvSectionTitle.setText(R.string.section_trending_templates)
        binding.headerTrendingTemplates.btnSeeAll.setOnClickListener {
            startActivity(CollectionActivity.createIntent(this, CollectionActivity.TYPE_TRENDING_TEMPLATES))
        }
        binding.rvTrendingTemplates.layoutManager =
            LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        binding.rvTrendingTemplates.adapter = TemplateAdapter(HomeCatalog.getTrendingTemplates()) { template ->
            startActivity(
                EditorActivity.createDrawableIntent(
                    context = this,
                    drawableRes = template.thumbRes
                )
            )
        }
    }

    private fun openPhotoItem(
        titleRes: Int,
        drawableRes: Int?,
        uriString: String?,
        sourceSectionRes: Int
    ) {
        if (!uriString.isNullOrBlank()) {
            startActivity(
                EditorActivity.createUriIntent(
                    context = this,
                    uri = Uri.parse(uriString)
                )
            )
        } else if (drawableRes != null) {
            startActivity(
                EditorActivity.createDrawableIntent(
                    context = this,
                    drawableRes = drawableRes
                )
            )
        }
    }

    private fun setupBottomNavigation() {
        binding.navHome.setOnClickListener { selectTab(Tab.HOME) }
        binding.navProjects.setOnClickListener { selectTab(Tab.PROJECTS) }
        binding.navCreate.setOnClickListener { openProjectEntrySheet() }
        binding.navTools.setOnClickListener { selectTab(Tab.TOOLS) }
        binding.navProfile.setOnClickListener { selectTab(Tab.PROFILE) }
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (activeTab != Tab.HOME) {
                    selectTab(Tab.HOME)
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
    }

    private fun selectTab(tab: Tab) {
        activeTab = tab
        updateBottomNavTint(tab)
        if (tab == Tab.HOME) {
            binding.homeScrollView.visibility = View.VISIBLE
            binding.secondaryTabContainer.visibility = View.GONE
            return
        }

        binding.homeScrollView.visibility = View.GONE
        binding.secondaryTabContainer.visibility = View.VISIBLE

        val fragment: Fragment = when (tab) {
            Tab.PROJECTS -> ProjectsTabFragment()
            Tab.TOOLS -> ToolsTabFragment()
            Tab.PROFILE -> ProfileTabFragment()
            Tab.HOME -> return
        }
        supportFragmentManager.beginTransaction()
            .replace(R.id.secondaryTabContainer, fragment)
            .commit()
    }

    private fun updateBottomNavTint(tab: Tab) {
        val activeColor = ContextCompat.getColor(this, R.color.accent_coral)
        val inactiveColor = ContextCompat.getColor(this, R.color.nav_inactive)

        fun applyTint(icon: ImageView, label: TextView, selected: Boolean) {
            val color = if (selected) activeColor else inactiveColor
            icon.imageTintList = ColorStateList.valueOf(color)
            label.setTextColor(color)
        }

        applyTint(binding.ivNavHome, binding.tvNavHome, tab == Tab.HOME)
        applyTint(binding.ivNavProjects, binding.tvNavProjects, tab == Tab.PROJECTS)
        applyTint(binding.ivNavTools, binding.tvNavTools, tab == Tab.TOOLS)
        applyTint(binding.ivNavProfile, binding.tvNavProfile, tab == Tab.PROFILE)
    }

    private fun isUriReadable(uri: Uri): Boolean = try {
        contentResolver.openInputStream(uri)?.use { true } ?: false
    } catch (_: Exception) {
        false
    }

    companion object {
        private const val STATE_ACTIVE_TAB = "state_active_tab"
    }
}
