package com.graden.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RampReadTest {
    @Test fun freeCurveSurvivesReload() {
        val r = Ramp.free(listOf(0f to 2f, 0.4f to 0.5f, 1f to 3f))
        assertEquals(r, Ramp.read(r))
    }
    @Test fun flatCurveIsNoCurve() {
        assertTrue(Ramp.read(Ramp.free(listOf(0f to 1f, 0.5f to 1f, 1f to 1f))).isEmpty())
    }
    @Test fun brokenSaveIsRepaired() {
        val good = Ramp.free(listOf(0f to 2f, 0.4f to 0.5f, 1f to 3f))
        val broken = good.map { it.coerceIn(0.1f, 10f) } // what older builds wrote back
        assertEquals(good, Ramp.read(broken))
        // Old builds' flat curve, broken the same way: back to no curve.
        assertTrue(Ramp.read(Ramp.free(listOf(0f to 1f, 0.5f to 1f, 1f to 1f)).map { it.coerceIn(0.1f, 10f) }).isEmpty())
    }
    @Test fun evenFormStillRead() {
        assertEquals(listOf(1f, 2f, 0.5f), Ramp.read(listOf(1f, 2f, 0.5f)))
    }
}
