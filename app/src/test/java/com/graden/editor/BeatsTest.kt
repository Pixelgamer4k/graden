package com.graden.editor

import org.junit.Assert.assertEquals
import org.junit.Test

class BeatsTest {
    private val c = Clip(1, 1, 1_000_000, 5_000_000, startUs = 2_000_000, beats = listOf(500_000, 1_500_000, 3_000_000, 6_000_000))

    @Test fun onlyWhatItPlays() = assertEquals(listOf(2_500_000L, 4_000_000L), c.beatTimes)
    @Test fun followsAMove() = assertEquals(listOf(10_500_000L, 12_000_000L), c.copy(startUs = 10_000_000).beatTimes)
    @Test fun followsSpeed() = assertEquals(listOf(2_250_000L, 3_000_000L), c.copy(speed = 2f).beatTimes)
    @Test fun followsATrim() = assertEquals(listOf(4_000_000L), c.copy(inUs = 2_000_000, startUs = 3_000_000).beatTimes)
}
