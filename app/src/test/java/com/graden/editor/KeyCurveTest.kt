package com.graden.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyCurveTest {
    private fun p(n: String) = KeyCurves.PRESETS.first { it.first == n }.second

    @Test fun presets() {
        assertEquals(26, KeyCurves.PRESETS.size + 2) // with Original and Custom
        assertEquals(0.3f, KeyCurves.LINEAR.at(0.3f), 1e-4f)
        for ((n, c) in KeyCurves.PRESETS) {
            assertEquals(n, 0f, c.at(0f), 1e-4f); assertEquals(n, 1f, c.at(1f), 1e-4f)
            // Stays in the range the editor shows.
            assertTrue(n, (0..200).all { c.at(it / 200f) in KeyCurves.YLO..KeyCurves.YHI })
            assertEquals(n, KeyCurves.nameOf(c))
        }
        assertEquals(0.5f, p("Ease").at(0.5f), 0.01f)
        assertTrue(p("EaseIn").at(0.5f) < 0.4f && p("EaseOut").at(0.5f) > 0.6f)
        // Nothing goes past either keyframe.
        for ((n, c) in KeyCurves.PRESETS) assertTrue(n, (0..400).all { c.at(it / 400f) in 0f..1f })
        // A curve saved with an overshoot still stops at the keyframes.
        val clip = KCurve(listOf(0f to 0f, 0.3f to 1.4f, 1f to 1f))
        assertTrue((0..100).all { clip.at(it / 100f) <= 1f })
        // Springs: more swings each.
        fun swings(c: KCurve) = (1 until 200).count { val a = c.at((it - 1) / 200f); val b = c.at(it / 200f); val d = c.at((it + 1) / 200f); (b - a) * (d - b) < 0 }
        val s = (1..6).map { swings(p("Damp$it")) }
        assertTrue(s.toString(), s.zipWithNext().all { (a, b) -> b > a })
        // A point is the peak: nothing overshoots between points on its own.
        val st = p("Stutter2")
        assertTrue((0..100).all { st.at(it / 100f) <= 1.0001f })
    }

    @Test fun saved() {
        val k = Key(1000L, curve = p("Damp3"))
        assertEquals(k.curve!!.pts, Key.fromJson(org.json.JSONArray(k.toJson().toString())).curve!!.pts)
        // The handle form written by one earlier build is still read.
        val old = org.json.JSONArray("[1000,0,0,1,0,1,1,0.42,0,0.58,1]")
        val c = Key.fromJson(old).curve!!
        assertEquals(0.5f, c.at(0.5f), 0.02f)
    }
}
