package com.example.engine

import android.content.Context
import com.example.data.StickerLibraryRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Coordinates one-time off-main-thread startup warmup of shared studio catalogs
 * and lightweight draft inspection so Splash -> Home -> Editor transitions stay instant.
 */
object AppStartupWarmup {

    private val warmupMutex = Mutex()

    @Volatile
    var isWarmed: Boolean = false
        private set

    @Volatile
    private var precheckedDraftSummary: RecoverableDraftSummary? = null

    @Volatile
    private var hasPrecheckedDraft: Boolean = false

    suspend fun warmUp(context: Context) {
        if (isWarmed) return
        val appCtx = context.applicationContext
        warmupMutex.withLock {
            if (isWarmed) return
            withContext(Dispatchers.IO) {
                runCatching { ColorStudioManager.ensureLoaded(appCtx) }
                runCatching { FontManager.ensureLoaded(appCtx) }
                runCatching { StickerLibraryRepository.ensureLoaded(appCtx) }
                runCatching { ImageFilterManager.getCustomPresets(appCtx) }
                runCatching {
                    precheckedDraftSummary = ProjectRecoveryManager.peekDraftSummary(appCtx)
                    hasPrecheckedDraft = true
                }
            }
            isWarmed = true
        }
    }

    suspend fun getRecoverableDraftSummary(context: Context): RecoverableDraftSummary? {
        val appCtx = context.applicationContext
        if (hasPrecheckedDraft) {
            hasPrecheckedDraft = false
            val cached = precheckedDraftSummary
            precheckedDraftSummary = null
            if (cached != null) return cached
        }
        return withContext(Dispatchers.IO) {
            runCatching { ProjectRecoveryManager.peekDraftSummary(appCtx) }.getOrNull()
        }
    }

    fun resetForTest() {
        isWarmed = false
        precheckedDraftSummary = null
        hasPrecheckedDraft = false
    }
}
