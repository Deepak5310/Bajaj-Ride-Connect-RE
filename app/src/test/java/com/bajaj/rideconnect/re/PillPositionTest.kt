package com.bajaj.rideconnect.re

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    @Test
    fun backgroundsReachBothScreenEdgesAndLeaveTheCameraGap() {
        for (onRight in listOf(false, true)) {
            val edge = checkNotNull(HudEdge.fit(53, onRight, 270 until 450, 48 until 693, 1.7f, 720))
            assertEquals(onRight, edge.onRight)
            assertEquals(286, edge.musicHeightPx)
            assertEquals(286, edge.controlsHeightPx)
        }
    }

    @Test
    fun smallerCutoutKeepsItsCenterAndFourPixelsOfClearance() {
        val edge = checkNotNull(HudEdge.fit(50, false, 280 until 359, 0 until 720, 2f, 720))
        assertEquals(276, edge.musicHeightPx)
        assertEquals(363, 720 - edge.controlsHeightPx)
    }

    @Test
    fun wideCameraAllowsTheGradientButKeepsTextAndIconsOutside() {
        val edge = checkNotNull(HudEdge.fit(85, false, 372 until 709, 64 until 1020, 3f, 1080))
        val controlsTop = 1080 - edge.controlsHeightPx
        assertEquals(148, controlsTop - edge.musicHeightPx)
        assertTrue(edge.musicHeightPx - edge.cameraPaddingPx <= 372)
        assertTrue(controlsTop + edge.cameraPaddingPx >= 709)
    }

    @Test
    fun systemBarsCanLeaveExactlyEnoughSpaceOnEitherSide() {
        fun fit(safe: IntRange) = HudEdge.fit(22, true, 120 until 200, safe, 1f, 320)
        val edge = checkNotNull(fit(20 until 284))
        assertEquals(116, edge.musicHeightPx)
        assertEquals(116, edge.controlsHeightPx)
        assertNull(fit(21 until 284))
        assertNull(fit(20 until 283))
    }

    @Test
    fun fallsBackToPillWhenEitherSectionCannotFit() {
        val screen = 20 until 300
        assertNull(HudEdge.fit(21, false, 140 until 180, screen, 1f, 320))
        assertNull(HudEdge.fit(30, true, IntRange.EMPTY, screen, 1f, 320))
        assertNull(HudEdge.fit(30, false, 35 until 100, screen, 1f, 320))
        assertNull(HudEdge.fit(30, true, 200 until 280, screen, 1f, 320))
        assertNull(HudEdge.fit(30, false, 60 until 305, screen, 1f, 320))
        assertNull(HudEdge.fit(30, false, 300 until 370, screen, 1f, 320))
    }

    @Test
    fun singleCutoutWinsOverEqualOrLargerOppositeInsets() {
        assertEquals(true, HudEdge.cameraOnRight(leftInset = 40, rightInset = 40, hasLeft = false, hasRight = true))
        assertEquals(false, HudEdge.cameraOnRight(leftInset = 40, rightInset = 40, hasLeft = true, hasRight = false))
        assertEquals(true, HudEdge.cameraOnRight(leftInset = 40, rightInset = 12, hasLeft = false, hasRight = true))
        assertEquals(false, HudEdge.cameraOnRight(leftInset = 12, rightInset = 40, hasLeft = true, hasRight = false))
    }

    @Test
    fun detectsCameraSideAcrossSingleAsymmetricAndSymmetricCutouts() {
        assertEquals(true, HudEdge.cameraOnRight(leftInset = 0, rightInset = 85, hasLeft = false, hasRight = true))
        assertEquals(false, HudEdge.cameraOnRight(leftInset = 85, rightInset = 0, hasLeft = true, hasRight = false))
        assertEquals(false, HudEdge.cameraOnRight(leftInset = 85, rightInset = 12, hasLeft = true, hasRight = true))
        assertEquals(true, HudEdge.cameraOnRight(leftInset = 12, rightInset = 85, hasLeft = true, hasRight = true))
        assertNull(HudEdge.cameraOnRight(leftInset = 40, rightInset = 40, hasLeft = true, hasRight = true))
        assertEquals(true, HudEdge.cameraOnRight(leftInset = 0, rightInset = 85, hasLeft = false, hasRight = false))
        assertEquals(false, HudEdge.cameraOnRight(leftInset = 85, rightInset = 0, hasLeft = false, hasRight = false))
        assertEquals(true, HudEdge.cameraOnRight(leftInset = 0, rightInset = 0, hasLeft = false, hasRight = true))
        assertEquals(false, HudEdge.cameraOnRight(leftInset = 0, rightInset = 0, hasLeft = true, hasRight = false))
        assertNull(HudEdge.cameraOnRight(leftInset = 0, rightInset = 0, hasLeft = true, hasRight = true))
        assertNull(HudEdge.cameraOnRight(leftInset = 0, rightInset = 0, hasLeft = false, hasRight = false))
    }
}
