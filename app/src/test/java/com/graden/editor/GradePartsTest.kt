package com.graden.editor

import org.junit.Assert.*
import org.junit.Test

class GradePartsTest {
    private val g = Grade(temp = 20f, contrast = 1.3f, saturation = 70f, gain = Wheel(0.1f, 0.2f, 0f, 0.1f), correctionMix = 0.8f,
        noise = NoiseLayer(tFrames = 3, tLuma = 10f, sLuma = 5f), lens = LensLayer(vignette = 0.3f), film = FilmLayer(grain = 0.4f, halation = 0.3f, lookMix = 0.7f),
        cst = Cst(inGamma = "X", tone = "None"), deflicker = DeflickerLayer(on = true), limiter = LimiterLayer(on = true),
        luts = listOf(LutLayer("a.cube", "A"), LutLayer("b.cube", "B")), secondaries = listOf(Secondary(name = "Skin", exposure = 1f)))

    @Test fun `every part together is the whole grade`() =
        assertEquals(g, GradeParts.apply(g, Grade(), GradeParts.of(g, true).map { it.id }.toSet()))

    @Test fun `no ids means all of it`() = assertEquals(g, GradeParts.apply(g, Grade(temp = -5f), null))

    @Test fun `only what is ticked changes`() {
        val mine = Grade(temp = -10f, film = FilmLayer(bloom = 0.5f), saturation = 40f)
        val r = GradeParts.apply(g, mine, setOf("fl.gr", "co.col"))
        assertEquals(-10f, r.temp); assertEquals(0.5f, r.film.bloom); assertEquals(0.4f, r.film.grain); assertEquals(70f, r.saturation); assertEquals(0f, r.film.halation)
    }

    @Test fun `used tells edited parts`() {
        val used = GradeParts.of(g, false).filter { it.used(g) }.map { it.id }.toSet()
        assertTrue(used.containsAll(listOf("co.bal", "co.tone", "co.col", "co.gain", "co.str", "nr.t", "nr.s", "ln.v", "fl.gr", "fl.hal", "fl.mix", "df", "out", "lu.0", "lu.1", "se.0", "cs.i", "cs.m")))
        assertFalse("co.cur" in used); assertFalse("fl.blo" in used); assertFalse("nr.m" in used)
        assertTrue(GradeParts.of(Grade(), true).none { it.used(Grade()) })
    }

    @Test fun `a lut already there is not added twice`() {
        val r = GradeParts.apply(g, Grade(luts = listOf(LutLayer("a.cube", "A", 0.2f))), setOf("lu.0", "lu.1"))
        assertEquals(listOf("a.cube", "b.cube"), r.luts.map { it.file }); assertEquals(1f, r.luts[0].strength)
    }
}
