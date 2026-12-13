package com.pixora.studio

import com.pixora.studio.managers.HomeCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeCatalogUnitTest {

    @Test
    fun `catalog provides all required home screen counts`() {
        assertEquals(3, HomeCatalog.getHeroSlides().size)
        assertEquals(8, HomeCatalog.getQuickActions().size)
        assertEquals(8, HomeCatalog.getPopularTools().size)
        assertEquals(6, HomeCatalog.getAiStudioItems().size)
        assertEquals(4, HomeCatalog.getSampleImages().size)
        assertEquals(3, HomeCatalog.getRecentProjects().size)
        assertEquals(4, HomeCatalog.getTrendingTemplates().size)
    }

    @Test
    fun `adding picked photo prepends to your photos without duplicates`() {
        val initialSize = HomeCatalog.getYourPhotos().size
        val uri = "content://media/picker/0/com.android.providers.media.photopicker/media/999"
        HomeCatalog.addPickedPhoto(uri)
        HomeCatalog.addPickedPhoto(uri)
        val updated = HomeCatalog.getYourPhotos()
        assertEquals(initialSize + 1, updated.size)
        assertTrue(updated.first().uriString == uri)
    }
}
