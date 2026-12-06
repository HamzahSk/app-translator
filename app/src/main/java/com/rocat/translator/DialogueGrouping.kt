package com.rocat.translator

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Pixel geometry kept independent of Android for regression tests. */
internal data class DialogueLine(val left: Int, val top: Int, val right: Int, val bottom: Int, val rotation: Float = 0f) {
    val height: Int get() = bottom - top
    val width: Int get() = right - left
}

/** Compare actual neighbouring lines, never a growing union that can bridge two bubbles. */
internal fun groupDialogueLines(lines: List<DialogueLine>, verticalGap: Float, horizontalGap: Float, sizeTolerance: Float, separated: (Int, Int) -> Boolean = { _, _ -> false }): List<List<Int>> {
    val groups = mutableListOf<MutableList<Int>>()
    for (index in lines.indices.sortedWith(compareBy<Int> { lines[it].top }.thenBy { lines[it].left })) {
        val next = lines[index]
        if (next.width <= 0 || next.height <= 0) continue
        val candidates = groups.mapNotNull { group ->
            val previous = lines[group.last()]
            val height = max(previous.height, next.height).toFloat()
            val gap = next.top - previous.bottom
            val overlap = min(previous.right, next.right) - max(previous.left, next.left)
            val centerDistance = abs((previous.left + previous.right - next.left - next.right) / 2f)
            val aligned = centerDistance <= height * (0.6f + horizontalGap.coerceIn(0f, 0.3f)) ||
                abs(previous.left - next.left) <= height * 0.5f
            // A shared horizontal corridor prevents gradual sideways chaining across panels.
            val corridor = min(group.minOf { lines[it].right }, next.right) - max(group.maxOf { lines[it].left }, next.left)
            val compatible = gap >= -min(previous.height, next.height) * 0.25f &&
                gap <= height * verticalGap.coerceIn(0f, 1.1f) &&
                overlap >= min(previous.width, next.width) * 0.35f && corridor > 0 && aligned &&
                group.all {
                    val member = lines[it]
                    abs(member.rotation - next.rotation) <= 12f &&
                        abs(member.height - next.height) <= max(member.height, next.height) * sizeTolerance.coerceIn(0f, 0.5f)
                }
            if (compatible && !separated(group.last(), index)) group to (max(gap, 0) + centerDistance * 0.25f) else null
        }
        val best = candidates.minByOrNull { it.second }?.first
        if (best == null) groups.add(mutableListOf(index)) else best.add(index)
    }
    return groups
}
