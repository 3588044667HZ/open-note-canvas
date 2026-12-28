package com.opennote.canvas.library

/** One kept page in the edit plan: original page index plus a clockwise rotation delta (degrees). */
data class PdfPageEntry(
    val originalIndex: Int,
    val rotationDelta: Int = 0,
)

/** One output page produced by [PdfEditPlan.toOperations]. */
data class PdfPageOperation(
    val outputIndex: Int,
    val originalIndex: Int,
    val rotationDelta: Int,
)

/**
 * Immutable page-edit plan for a PDF with [pageCount] original pages: the ordered list of kept
 * pages (deleted pages are simply removed) plus per-page clockwise rotation deltas (0/90/180/270).
 * Every mutating helper returns a new plan; out-of-range, no-op and disallowed operations return
 * this instance unchanged.
 */
data class PdfEditPlan(
    val pageCount: Int,
    val pages: List<PdfPageEntry> = defaultPages(pageCount),
) {
    val remainingPages: Int
        get() = pages.size

    val isModified: Boolean
        get() = pages != defaultPages(pageCount)

    fun rotateLeft(index: Int): PdfEditPlan = rotateBy(index, -90)

    fun rotateRight(index: Int): PdfEditPlan = rotateBy(index, 90)

    fun moveUp(index: Int): PdfEditPlan {
        if (index <= 0 || index >= pages.size) return this
        return withPages(swapped(index, index - 1))
    }

    fun moveDown(index: Int): PdfEditPlan {
        if (index < 0 || index >= pages.size - 1) return this
        return withPages(swapped(index, index + 1))
    }

    /** Removes the page at [index]; the last remaining page can never be deleted. */
    fun delete(index: Int): PdfEditPlan {
        if (index !in pages.indices || pages.size <= 1) return this
        return withPages(pages.filterIndexed { i, _ -> i != index })
    }

    /** Restores the original page order and rotations and drops all deletions. */
    fun reset(): PdfEditPlan = PdfEditPlan(pageCount)

    /** Alias of [reset] (restore original pages). */
    fun restore(): PdfEditPlan = reset()

    /** Final output order/rotations; empty when no pages are kept. */
    fun toOperations(): List<PdfPageOperation> =
        pages.mapIndexed { outIndex, entry ->
            PdfPageOperation(
                outputIndex = outIndex,
                originalIndex = entry.originalIndex,
                rotationDelta = normalizeDelta(entry.rotationDelta),
            )
        }

    private fun rotateBy(index: Int, delta: Int): PdfEditPlan {
        if (index !in pages.indices) return this
        val current = pages[index]
        val next = normalizeDelta(current.rotationDelta + delta)
        if (next == current.rotationDelta) return this
        return withPages(
            pages.mapIndexed { i, entry ->
                if (i == index) entry.copy(rotationDelta = next) else entry
            },
        )
    }

    private fun swapped(a: Int, b: Int): List<PdfPageEntry> {
        val list = pages.toMutableList()
        val tmp = list[a]
        list[a] = list[b]
        list[b] = tmp
        return list
    }

    private fun withPages(next: List<PdfPageEntry>): PdfEditPlan =
        if (next == pages) this else copy(pages = next)

    companion object {
        /** Snaps any degree value to the nearest clockwise delta in {0, 90, 180, 270}. */
        fun normalizeDelta(delta: Int): Int {
            val r = ((delta % 360) + 360) % 360
            return (((r + 45) / 90) * 90) % 360
        }

        fun defaultPages(pageCount: Int): List<PdfPageEntry> {
            if (pageCount <= 0) return emptyList()
            return (0 until pageCount).map { PdfPageEntry(it, 0) }
        }
    }
}
