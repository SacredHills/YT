package io.github.sacredhills.mytube

import io.github.sacredhills.mytube.core.Chunks
import io.github.sacredhills.mytube.core.Chunks.Range
import org.junit.Assert.assertEquals
import org.junit.Test

class ChunksTest {
    private fun ranges(plan: Chunks, fileSize: Long, tellSize: Boolean): List<Range> = generateSequence {
        plan.next()?.also {
            if (tellSize) plan.size = fileSize
            plan.read(minOf(it.length, fileSize - it.position).toInt())
        }
    }.toList()

    @Test fun walksTheWholeFile() {
        val expected = listOf(Range(0, 10), Range(10, 10), Range(20, 5))
        assertEquals(expected, ranges(Chunks(0, -1, 10), 25, tellSize = true))
    }

    @Test fun stopsOnAShortAnswerWhenTheSizeIsUnknown() {
        assertEquals(listOf(Range(0, 10), Range(10, 10)), ranges(Chunks(0, -1, 10), 15, tellSize = false))
    }

    @Test fun keepsToTheAskedPart() {
        assertEquals(listOf(Range(100, 10), Range(110, 2)), ranges(Chunks(100, 12, 10), 1000, tellSize = true))
    }
}
