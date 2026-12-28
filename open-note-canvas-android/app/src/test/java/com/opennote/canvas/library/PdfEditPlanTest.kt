package com.opennote.canvas.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfEditPlanTest {

    private fun order(plan: PdfEditPlan): List<Int> = plan.pages.map { it.originalIndex }

    private fun deltas(plan: PdfEditPlan): List<Int> = plan.pages.map { it.rotationDelta }

    @Test
    fun initialPlanIsIdentityAndUnmodified() {
        val plan = PdfEditPlan(5)
        assertEquals(5, plan.pageCount)
        assertEquals(5, plan.remainingPages)
        assertEquals(listOf(0, 1, 2, 3, 4), order(plan))
        assertEquals(listOf(0, 0, 0, 0, 0), deltas(plan))
        assertFalse(plan.isModified)
        assertEquals(
            listOf(
                PdfPageOperation(0, 0, 0),
                PdfPageOperation(1, 1, 0),
                PdfPageOperation(2, 2, 0),
                PdfPageOperation(3, 3, 0),
                PdfPageOperation(4, 4, 0),
            ),
            plan.toOperations(),
        )
    }

    @Test
    fun emptyPageCountPlanIsSafe() {
        val plan = PdfEditPlan(0)
        assertEquals(0, plan.remainingPages)
        assertFalse(plan.isModified)
        assertTrue(plan.toOperations().isEmpty())
        assertSame(plan, plan.delete(0))
        assertSame(plan, plan.rotateRight(0))
        assertSame(plan, plan.moveUp(0))
        assertSame(plan, plan.moveDown(0))
    }

    @Test
    fun rotateRightAndLeftWrapModulo360() {
        val start = PdfEditPlan(5)
        val r1 = start.rotateRight(2)
        assertEquals(90, r1.pages[2].rotationDelta)
        assertTrue(r1.isModified)
        assertEquals(listOf(0, 0, 90, 0, 0), deltas(r1))

        val r2 = r1.rotateRight(2)
        assertEquals(180, r2.pages[2].rotationDelta)
        val r3 = r2.rotateRight(2)
        assertEquals(270, r3.pages[2].rotationDelta)
        val r4 = r3.rotateRight(2)
        assertEquals(0, r4.pages[2].rotationDelta)
        assertFalse("four right rotations restore original", r4.isModified)

        val l1 = start.rotateLeft(0)
        assertEquals(270, l1.pages[0].rotationDelta)
        val l2 = l1.rotateLeft(0)
        assertEquals(180, l2.pages[0].rotationDelta)
        val l3 = l2.rotateLeft(0)
        assertEquals(90, l3.pages[0].rotationDelta)
        val l4 = l3.rotateLeft(0)
        assertEquals(0, l4.pages[0].rotationDelta)
        assertFalse(l4.isModified)

        assertEquals(0, start.rotateRight(1).rotateLeft(1).pages[1].rotationDelta)
        assertEquals(90, start.rotateRight(1).rotateRight(1).rotateLeft(1).pages[1].rotationDelta)
        assertEquals(180, start.rotateRight(1).rotateRight(1).pages[1].rotationDelta)
    }

    @Test
    fun rotateIsBoundsSafeAndImmutable() {
        val plan = PdfEditPlan(3)
        assertSame(plan, plan.rotateLeft(-1))
        assertSame(plan, plan.rotateRight(3))
        assertSame(plan, plan.rotateRight(99))
        val rotated = plan.rotateRight(1)
        assertEquals("source plan must not change", 0, plan.pages[1].rotationDelta)
        assertEquals(90, rotated.pages[1].rotationDelta)
        assertEquals(0, rotated.pages[0].rotationDelta)
        assertEquals(0, rotated.pages[2].rotationDelta)
    }

    @Test
    fun moveUpAndMoveDownSwapAndAreBoundsSafe() {
        val start = PdfEditPlan(5)
        assertSame(start, start.moveUp(0))
        assertSame(start, start.moveDown(4))
        assertSame(start, start.moveUp(-1))
        assertSame(start, start.moveDown(5))

        val movedUp = start.moveUp(2)
        assertEquals(listOf(0, 2, 1, 3, 4), order(movedUp))
        assertTrue(movedUp.isModified)
        val back = movedUp.moveDown(1)
        assertEquals("moving down the same page restores order", order(start), order(back))
        assertFalse(back.isModified)

        val movedDown = start.moveDown(0)
        assertEquals(listOf(1, 0, 2, 3, 4), order(movedDown))
        val lastUp = movedDown.moveUp(4)
        assertEquals(listOf(1, 0, 2, 4, 3), order(lastUp))
        assertEquals(listOf(0, 0, 0, 0, 0), deltas(lastUp))
    }

    @Test
    fun deleteRemovesPagesInOrderAndBoundsSafe() {
        val start = PdfEditPlan(5)
        assertSame(start, start.delete(-1))
        assertSame(start, start.delete(5))

        val deleted = start.delete(1)
        assertEquals(listOf(0, 2, 3, 4), order(deleted))
        assertEquals(4, deleted.remainingPages)
        assertTrue(deleted.isModified)
        val deletedTwice = deleted.delete(3)
        assertEquals(listOf(0, 2, 3), order(deletedTwice))
        assertSame(deletedTwice, deletedTwice.delete(3))
    }

    @Test
    fun deleteNeverRemovesTheLastRemainingPage() {
        val single = PdfEditPlan(1)
        assertSame(single, single.delete(0))
        assertEquals(1, single.remainingPages)
        assertFalse(single.isModified)

        val two = PdfEditPlan(2)
        val one = two.delete(0)
        assertEquals(listOf(1), order(one))
        assertEquals(1, one.remainingPages)
        assertSame("last page cannot be deleted", one, one.delete(0))
        assertEquals(listOf(1), order(one))
    }

    @Test
    fun resetAndRestoreDiscardAllEdits() {
        val edited = PdfEditPlan(5)
            .rotateRight(0)
            .rotateLeft(3)
            .moveDown(1)
            .delete(4)
        assertTrue(edited.isModified)
        assertEquals(4, edited.remainingPages)

        val reset = edited.reset()
        assertEquals(listOf(0, 1, 2, 3, 4), order(reset))
        assertEquals(listOf(0, 0, 0, 0, 0), deltas(reset))
        assertFalse(reset.isModified)

        val restored = edited.restore()
        assertEquals(order(reset), order(restored))
        assertEquals(deltas(reset), deltas(restored))
        assertFalse(restored.isModified)
    }

    @Test
    fun toOperationsReflectsOrderDeletionAndRotation() {
        val plan = PdfEditPlan(5)
            .delete(1)            // [0, 2, 3, 4]
            .moveUp(2)            // [0, 3, 2, 4]
            .rotateRight(1)       // original 3 -> +90
            .rotateLeft(3)        // original 4 -> +270
        assertEquals(
            listOf(
                PdfPageOperation(0, 0, 0),
                PdfPageOperation(1, 3, 90),
                PdfPageOperation(2, 2, 0),
                PdfPageOperation(3, 4, 270),
            ),
            plan.toOperations(),
        )
        assertEquals(listOf(0, 90, 180, 270), listOf(0, 90, 180, 270).map { PdfEditPlan.normalizeDelta(it) })
        assertEquals(0, PdfEditPlan.normalizeDelta(360))
        assertEquals(270, PdfEditPlan.normalizeDelta(-90))
        assertEquals(90, PdfEditPlan.normalizeDelta(-270))
    }

    @Test
    fun editedPdfCopyNameUsesStemSuffixAndStripsUnsafeCharacters() {
        assertEquals("report (edited).pdf", editedPdfCopyName("report.pdf"))
        assertEquals("My Thesis (edited).pdf", editedPdfCopyName("My Thesis.PDF"))
        assertEquals("notes (edited).pdf", editedPdfCopyName("notes"))
        assertEquals("file (edited).pdf", editedPdfCopyName("dir/sub\\file?.pdf"))
        assertEquals("a b c d (edited).pdf", editedPdfCopyName("  a:b*c\nd.pdf  "))
        assertEquals("document (edited).pdf", editedPdfCopyName(""))
        assertEquals("document (edited).pdf", editedPdfCopyName("   "))
        assertEquals("document (edited).pdf", editedPdfCopyName("***.pdf"))
        assertEquals(
            "already (edited) (edited).pdf",
            editedPdfCopyName("already (edited).pdf"),
        )
    }

    @Test
    fun editedPdfCopyNameCapsStemLength() {
        val longName = "x".repeat(300) + ".pdf"
        val result = editedPdfCopyName(longName)
        assertTrue(result.endsWith(" (edited).pdf"))
        assertTrue("name too long: ${result.length}", result.length <= 120 + " (edited).pdf".length)
        assertEquals("x".repeat(120) + " (edited).pdf", result)
    }
}
