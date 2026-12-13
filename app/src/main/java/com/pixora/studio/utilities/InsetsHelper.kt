package com.pixora.studio.utilities

import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import kotlin.math.max

object InsetsHelper {

    private val barAndCutoutMask =
        WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()

    fun applyEdgeToEdgePadding(
        topTarget: View,
        bottomTarget: View,
        horizontalTargets: List<View> = emptyList()
    ) {
        val initialTop = topTarget.paddingTop
        val initialTopLeft = topTarget.paddingLeft
        val initialTopRight = topTarget.paddingRight

        val initialBottom = bottomTarget.paddingBottom
        val initialBottomLeft = bottomTarget.paddingLeft
        val initialBottomRight = bottomTarget.paddingRight

        ViewCompat.setOnApplyWindowInsetsListener(topTarget) { view, insets ->
            val bars = insets.getInsets(barAndCutoutMask)
            view.updatePadding(
                left = initialTopLeft + bars.left,
                top = initialTop + bars.top,
                right = initialTopRight + bars.right
            )
            insets
        }
        ViewCompat.setOnApplyWindowInsetsListener(bottomTarget) { view, insets ->
            val bars = insets.getInsets(barAndCutoutMask)
            view.updatePadding(
                left = initialBottomLeft + bars.left,
                right = initialBottomRight + bars.right,
                bottom = initialBottom + bars.bottom
            )
            insets
        }

        horizontalTargets.forEach { target ->
            val initL = target.paddingLeft
            val initR = target.paddingRight
            ViewCompat.setOnApplyWindowInsetsListener(target) { view, insets ->
                val bars = insets.getInsets(barAndCutoutMask)
                view.updatePadding(
                    left = initL + bars.left,
                    right = initR + bars.right
                )
                insets
            }
        }
    }

    fun applySingleRootInsets(root: View) {
        val initialLeft = root.paddingLeft
        val initialTop = root.paddingTop
        val initialRight = root.paddingRight
        val initialBottom = root.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(barAndCutoutMask)
            view.updatePadding(
                left = initialLeft + bars.left,
                top = initialTop + bars.top,
                right = initialRight + bars.right,
                bottom = initialBottom + bars.bottom
            )
            insets
        }
    }

    fun applyBottomSheetInsets(root: View) {
        val initialLeft = root.paddingLeft
        val initialRight = root.paddingRight
        val initialBottom = root.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(barAndCutoutMask or WindowInsetsCompat.Type.ime())
            view.updatePadding(
                left = initialLeft + bars.left,
                right = initialRight + bars.right,
                bottom = max(initialBottom, initialBottom + bars.bottom)
            )
            insets
        }
    }
}
