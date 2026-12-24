package com.bajaj.rideconnect.re

import org.junit.Assert.assertEquals
import org.junit.Test

class PillPositionTest {
    private val pill = PillPosition(0.5f).apply { setBounds(56, 688, 96, 16) }

    @Test
    fun startsCenteredAndClampsInsideSystemBars() {
        assertEquals(324, pill.y)
        pill.moveBy(-900f)
        assertEquals(72, pill.y)
        pill.moveBy(10f)
        assertEquals(82, pill.y)
        pill.moveBy(900f)
        assertEquals(576, pill.y)
    }

    @Test
    fun smallDeltasAccumulateWithoutRoundingEachFrame() {
        repeat(100) { pill.moveBy(0.2f) }
        assertEquals(344, pill.y)
        pill.moveBy(-20f)
        assertEquals(324, pill.y)
    }

    @Test
    fun restoresRelativeHeightAcrossRotationAndRestart() {
        pill.moveBy(-126f)
        val restored = PillPosition(pill.fraction)
        restored.setBounds(60, 1528, 96, 16)
        assertEquals(411, restored.y)
        restored.setBounds(56, 688, 96, 16)
        assertEquals(pill.y, restored.y)
    }

    @Test
    fun tinyWindowPreservesThePreviousPosition() {
        pill.moveBy(126f)
        pill.setBounds(20, 126, 96, 16)
        pill.moveBy(-300f)
        assertEquals(25, pill.y)
        pill.setBounds(56, 688, 96, 16)
        assertEquals(450, pill.y)
    }
}
