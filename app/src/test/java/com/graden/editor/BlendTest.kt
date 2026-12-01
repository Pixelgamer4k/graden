package com.graden.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BlendTest {
    @Test fun everyModeListedOnce() {
        assertEquals(Blend.COUNT, Blend.NAMES.size)
        assertEquals(Blend.COUNT, Blend.HINTS.size)
        val grouped = Blend.FAMILIES.flatMap { it.second }
        assertEquals((0 until Blend.COUNT).toList(), grouped.sorted())
        // The export shader knows every mode by number.
        for (m in 1 until Blend.COUNT) if (m != Blend.ADD) assertTrue("mode $m", Blend.GLSL.contains("m == $m)"))
        assertTrue(Blend.GLSL.contains("uMode == 7"))
    }
}
