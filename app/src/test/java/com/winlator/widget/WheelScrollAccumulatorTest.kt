package com.winlator.widget

import org.junit.Assert.assertEquals
import org.junit.Test

class WheelScrollAccumulatorTest {
    @Test
    fun wholeStepsPassThroughUnchanged() {
        val acc = WheelScrollAccumulator()
        assertEquals(1, acc.add(1f))
        assertEquals(-1, acc.add(-1f))
        assertEquals(3, acc.add(3f))
    }

    @Test
    fun fractionalValuesAddUpToSteps() {
        val acc = WheelScrollAccumulator()
        assertEquals(0, acc.add(0.4f))
        assertEquals(0, acc.add(0.4f))
        assertEquals(1, acc.add(0.4f))
        assertEquals(0, acc.add(0.5f))
        assertEquals(1, acc.add(0.5f))
    }

    @Test
    fun directionChangeDropsRemainder() {
        val acc = WheelScrollAccumulator()
        assertEquals(0, acc.add(0.9f))
        assertEquals(0, acc.add(-0.5f))
        assertEquals(-1, acc.add(-0.5f))
    }

    @Test
    fun zeroAndNaNAreIgnored() {
        val acc = WheelScrollAccumulator()
        assertEquals(0, acc.add(0.6f))
        assertEquals(0, acc.add(0f))
        assertEquals(0, acc.add(Float.NaN))
        assertEquals(1, acc.add(0.6f))
    }
}
