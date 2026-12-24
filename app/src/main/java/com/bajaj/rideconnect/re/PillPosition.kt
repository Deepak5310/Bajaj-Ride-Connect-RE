package com.bajaj.rideconnect.re

import kotlin.math.roundToInt

/** Keep the same relative position when the available screen height changes. */
internal class PillPosition(initialFraction: Float) {
    var fraction = initialFraction.coerceIn(0f, 1f)
        private set
    private var start = 0
    private var travel = 0

    val y: Int get() = start + (fraction * travel).roundToInt()

    fun setBounds(top: Int, bottom: Int, height: Int, margin: Int) {
        val space = (bottom - top - height).coerceAtLeast(0)
        val inset = margin.coerceAtMost(space / 2)
        start = top + inset
        travel = space - 2 * inset
    }

    fun moveBy(pixels: Float) {
        if (travel > 0) fraction = (fraction + pixels / travel).coerceIn(0f, 1f)
    }

    companion object {
        const val HEIGHT_DP = 48
    }
}
