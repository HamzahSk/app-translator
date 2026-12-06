package com.rocat.translator

import org.junit.Assert.assertEquals
import org.junit.Test

class DialogueGroupingTest {
    private fun group(vararg lines: DialogueLine): List<List<Int>> = groupDialogueLines(lines.toList(), 1.3f, .3f, .35f)

    @Test fun `centered lines of different widths stay in one bubble`() {
        assertEquals(
            listOf(listOf(0, 1, 2)),
            group(
                DialogueLine(100, 100, 220, 120),
                DialogueLine(80, 125, 240, 145),
                DialogueLine(120, 150, 200, 170),
            ),
        )
    }

    @Test fun `adjacent bubbles on same row remain separate`() {
        assertEquals(
            listOf(listOf(0, 2), listOf(1, 3)),
            group(
                DialogueLine(10, 10, 90, 30),
                DialogueLine(110, 10, 190, 30),
                DialogueLine(15, 35, 85, 55),
                DialogueLine(115, 35, 185, 55),
            ),
        )
    }

    @Test fun `large vertical gap and large sound effect stay separate`() {
        assertEquals(
            listOf(listOf(0), listOf(1), listOf(2)),
            group(
                DialogueLine(10, 10, 100, 30),
                DialogueLine(10, 70, 100, 90),
                DialogueLine(10, 95, 100, 155),
            ),
        )
    }

    @Test fun `diagonal chain cannot grow a union across panels`() {
        assertEquals(
            listOf(listOf(0), listOf(1), listOf(2)),
            group(
                DialogueLine(0, 0, 100, 20),
                DialogueLine(60, 25, 160, 45),
                DialogueLine(120, 50, 220, 70),
            ),
        )
    }

    @Test fun `overlapping line pairs cannot bridge a growing union`() {
        assertEquals(
            listOf(listOf(0, 1), listOf(2)),
            group(
                DialogueLine(0, 0, 20, 20),
                DialogueLine(10, 25, 30, 45),
                DialogueLine(20, 50, 40, 70),
            ),
        )
    }

    @Test fun `separator and different rotation veto nearby lines`() {
        val lines = listOf(DialogueLine(0, 0, 100, 20), DialogueLine(0, 25, 100, 45))
        assertEquals(listOf(listOf(0), listOf(1)), groupDialogueLines(lines, 1f, .3f, .35f) { _, _ -> true })
        assertEquals(listOf(listOf(0), listOf(1)), group(lines[0], lines[1].copy(rotation = 30f)))
    }

    @Test fun `reading order and empty geometry are deterministic`() {
        assertEquals(
            listOf(listOf(2, 0)),
            group(
                DialogueLine(0, 25, 100, 45),
                DialogueLine(0, 0, 0, 20),
                DialogueLine(0, 0, 100, 20),
            ),
        )
    }
}
