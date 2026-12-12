package com.example.utils

import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding

object InsetsHelper {

    fun applyEdgeToEdgePadding(
        topTarget: View,
        bottomTarget: View
    ) {
        val initialTop = topTarget.paddingTop
        val initialBottom = bottomTarget.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(topTarget) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.updatePadding(top = initialTop + bars.top)
            insets
        }
        ViewCompat.setOnApplyWindowInsetsListener(bottomTarget) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.updatePadding(bottom = initialBottom + bars.bottom)
            insets
        }
    }

    fun applySingleRootInsets(root: View) {
        val initialTop = root.paddingTop
        val initialBottom = root.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.updatePadding(
                top = initialTop + bars.top,
                bottom = initialBottom + bars.bottom
            )
            insets
        }
    }
}
