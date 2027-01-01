package com.bajaj.rideconnect.re

import kotlin.math.roundToInt

/** Keep the same relative position when the available screen height changes. */
internal class PillPosition(initialFraction: Float) {
    var fraction = initialFraction.coerceIn(0f, 1f)
        private set
    private var start = 0
    private var travel = 0
    private var blocked = IntRange.EMPTY

    val y: Int get() = start + (fraction * travel).roundToInt()

    fun setBounds(top: Int, bottom: Int, height: Int, margin: Int, camera: IntRange = IntRange.EMPTY) {
        val space = (bottom - top - height).coerceAtLeast(0)
        val inset = margin.coerceAtMost(space / 2)
        start = top + inset
        travel = space - 2 * inset
        blocked = if (camera.isEmpty()) IntRange.EMPTY else (camera.first - height - inset + 1)..(camera.last + inset)
        settle()
    }

    fun moveBy(pixels: Float) { if (travel > 0) fraction = (fraction + pixels / travel).coerceIn(0f, 1f) }

    // Let the finger cross the cutout freely. Only adjust the resting position.
    fun settle() {
        val current = y
        if (travel == 0 || current !in blocked) return
        val above = blocked.first - 1
        val below = blocked.last + 1
        val target = when {
            above >= start && (below > start + travel || current - above <= below - current) -> above
            below <= start + travel -> below
            else -> return
        }
        fraction = (target - start).toFloat() / travel
    }

    companion object {
        const val HEIGHT_DP = 48
    }
}

/** Keep the gap centered on the camera, independent of the display density. */
internal data class HudEdge(
    val widthPx: Int, val onRight: Boolean, val musicHeightPx: Int, val controlsHeightPx: Int, val cameraPaddingPx: Int
) {
    companion object {
        const val MIN_TOUCH_DP = 48
        private const val CAMERA_PX = 140
        private const val CLEARANCE_PX = 4

        fun cameraOnRight(leftInset: Int, rightInset: Int, hasLeft: Boolean, hasRight: Boolean): Boolean? = when {
            // Safe insets can include curved screen edges even on the side without a camera.
            hasLeft != hasRight -> hasRight
            leftInset != rightInset -> rightInset > leftInset
            else -> null
        }

        fun fit(widthPx: Int, onRight: Boolean, camera: IntRange, safe: IntRange, density: Float, screenHeight: Int): HudEdge? {
            if (widthPx < 22 * density || camera.isEmpty() || camera.first < 0 || camera.last >= screenHeight) return null
            val span = camera.last - camera.first + 1
            val height = minOf(span, CAMERA_PX)
            val top = camera.first + (span - height) / 2
            val musicHeight = top - CLEARANCE_PX
            val controlsTop = top + height + CLEARANCE_PX
            // Only the background may extend into the reported cutout on larger displays.
            val padding = maxOf((9 * density).roundToInt(), camera.last + 1 - controlsTop)
            if (musicHeight - safe.first - padding < 87 * density || safe.last + 1 - controlsTop - padding < 71 * density) return null
            return HudEdge(widthPx, onRight, musicHeight, screenHeight - controlsTop, padding)
        }
    }
}
