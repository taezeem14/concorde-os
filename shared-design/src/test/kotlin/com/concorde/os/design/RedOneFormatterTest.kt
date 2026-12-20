package com.concorde.os.design

import com.concorde.os.design.motion.OxygenMotion
import com.concorde.os.design.theme.RedOneFormatter
import com.concorde.os.design.theme.RedOneSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RedOneFormatterTest {
    @Test
    fun `parseRedOneSegments handles empty string`() {
        assertEquals(emptyList<RedOneSegment>(), RedOneFormatter.parseRedOneSegments(""))
    }

    @Test
    fun `parseRedOneSegments coalesces consecutive ones and non-ones`() {
        val segments = RedOneFormatter.parseRedOneSegments("11:41")
        assertEquals(
            listOf(
                RedOneSegment("11", isRedOne = true),
                RedOneSegment(":4", isRedOne = false),
                RedOneSegment("1", isRedOne = true),
            ),
            segments,
        )
    }

    @Test
    fun `parseRedOneSegments handles string without ones`() {
        val segments = RedOneFormatter.parseRedOneSegments("09:30")
        assertEquals(
            listOf(RedOneSegment("09:30", isRedOne = false)),
            segments,
        )
    }

    @Test
    fun `rubberBandDisplacement bounds overshoot strictly under maxStretchPx`() {
        val pos = OxygenMotion.computeRubberBandDisplacement(rawDeltaPx = 600f, maxStretchPx = 140f)
        val neg = OxygenMotion.computeRubberBandDisplacement(rawDeltaPx = -600f, maxStretchPx = 140f)
        assertTrue(pos in 1f..140f)
        assertEquals(-pos, neg, 0.001f)
    }
}
