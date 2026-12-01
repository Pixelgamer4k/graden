package com.graden.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RampTest {
    @Test fun curvePassesThroughPointsAndRoundTrips() {
        for ((name, r) in Ramp.PRESETS + ("flat" to Ramp.free(listOf(0f to 2f, 1f to 2f)))) {
            for ((u, v) in Ramp.points(r)) assertEquals("$name at $u", v, Ramp.speedAtSrc(r, u), v * 0.002f)
            val len = 4_000_000L
            val t = Ramp.table(r, len)
            for (i in 1 until t.size) assertTrue("$name table rises", t[i] > t[i - 1])
            for (k in 0..20) {
                val src = len * k / 20
                val back = Ramp.srcOf(r, len, Ramp.localOf(r, len, src))
                assertTrue("$name round trip $src -> $back", kotlin.math.abs(back - src) < 2_000)
            }
            // Never outside the range of its own points (no overshoot).
            val lo = Ramp.points(r).minOf { it.second }; val hi = Ramp.points(r).maxOf { it.second }
            for (k in 0..400) { val s = Ramp.speedAtSrc(r, k / 400f); assertTrue("$name overshoot $s", s >= lo * 0.999f && s <= hi * 1.001f) }
        }
        // Flat 2×: 4 s of source plays in 2 s.
        assertEquals(2_000_000f, Ramp.table(Ramp.free(listOf(0f to 2f, 1f to 2f)), 4_000_000L).last(), 2_000f)
        // A slice of a curve keeps its speeds.
        val m = Ramp.PRESETS.first().second
        val s = Ramp.slice(m, 0.3f, 0.8f)
        for (k in 0..10) { val u = k / 10f; assertEquals(Ramp.speedAtSrc(m, 0.3f + u * 0.5f), Ramp.speedAtSrc(s, u), 0.25f) }
    }
}
