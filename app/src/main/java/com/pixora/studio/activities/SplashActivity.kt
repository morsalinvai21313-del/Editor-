package com.pixora.studio.activities

import android.app.Application
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import com.pixora.studio.databinding.ActivitySplashBinding
import com.pixora.studio.managers.AppStartupWarmup
import com.pixora.studio.utilities.InsetsHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import com.pixora.studio.R

class SplashViewModel(application: Application) : AndroidViewModel(application) {

    private val started = AtomicBoolean(false)
    private val _isReady = MutableStateFlow(AppStartupWarmup.isWarmed)
    val isReady: StateFlow<Boolean> = _isReady.asStateFlow()

    fun ensureInitializationStarted() {
        if (_isReady.value) return
        if (!started.compareAndSet(false, true)) return
        viewModelScope.launch {
            AppStartupWarmup.warmUp(getApplication())
            _isReady.value = true
        }
    }
}

class SplashActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySplashBinding
    private val viewModel: SplashViewModel by viewModels()
    private val hasNavigated = AtomicBoolean(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivitySplashBinding.inflate(layoutInflater)
        setContentView(binding.root)

        InsetsHelper.applyEdgeToEdgePadding(
            topTarget = binding.rootSplash,
            bottomTarget = binding.splashLoadingIndicator
        )

        if (savedInstanceState == null) {
            binding.splashBrandContainer.alpha = 0f
            binding.splashBrandContainer.scaleX = 0.96f
            binding.splashBrandContainer.scaleY = 0.96f
            binding.splashBrandContainer.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(180L)
                .start()
        }

        viewModel.ensureInitializationStarted()

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.isReady.collect { ready ->
                    if (ready) {
                        navigateToHomeOnce()
                    }
                }
            }
        }
    }

    private fun navigateToHomeOnce() {
        if (isFinishing || isDestroyed) return
        if (!hasNavigated.compareAndSet(false, true)) return
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        startActivity(intent)
        finish()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(
                OVERRIDE_TRANSITION_OPEN,
                android.R.anim.fade_in,
                android.R.anim.fade_out
            )
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        }
    }
}
