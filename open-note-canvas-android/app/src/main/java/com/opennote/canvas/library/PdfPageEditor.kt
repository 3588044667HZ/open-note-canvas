package com.opennote.canvas.library

import android.content.Context
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageTree
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.OutputStream

/**
 * Applies a [PdfEditPlan] (page order, deletions, clockwise rotation deltas) to [inputPdf] with
 * PdfBox-Android and writes the edited PDF to [output]. The loaded document is edited in place in
 * memory: inherited page attributes are materialized onto kept pages, the page tree is rebuilt in
 * plan order (deleted pages are dropped), then each kept page /Rotate is set to
 * `(original + delta) mod 360`. Reusing the same document keeps all resources/content/annotations
 * intact (cross-document `importPage` shallow-copies resource references) and never writes to
 * [inputPdf]. PdfBox uses the same 24MB mixed-memory + temp-dir settings as export, and the temp
 * dir is always cleaned up.
 */
object PdfPageEditor {

    fun apply(context: Context, inputPdf: File, plan: PdfEditPlan, output: OutputStream) {
        PdfBoxResources.ensureInitialized(context)
        apply(inputPdf, plan, output, PdfBoxMemory.cacheBaseDir(context))
    }

    fun apply(context: Context, inputPdf: File, plan: PdfEditPlan, output: File) {
        PdfBoxResources.ensureInitialized(context)
        apply(inputPdf, plan, output, PdfBoxMemory.cacheBaseDir(context))
    }

    fun apply(
        inputPdf: File,
        plan: PdfEditPlan,
        output: File,
        tempBaseDir: File = PdfBoxMemory.defaultBaseDir(),
    ) {
        try {
            output.outputStream().use { stream ->
                apply(inputPdf, plan, stream, tempBaseDir)
            }
        } catch (t: Throwable) {
            runCatching { if (output.exists()) output.delete() }
            throw t
        }
    }

    fun apply(
        inputPdf: File,
        plan: PdfEditPlan,
        output: OutputStream,
        tempBaseDir: File = PdfBoxMemory.defaultBaseDir(),
    ) {
        if (!inputPdf.isFile || inputPdf.length() <= 0L) throw IOException("PDF file is not available")
        if (plan.remainingPages <= 0) throw IOException("At least one page must remain")
        val tempDir = PdfBoxMemory.newTempDir(tempBaseDir)
        try {
            FileInputStream(inputPdf).use { input ->
                PDDocument.load(input, PdfBoxMemory.memorySetting(tempDir)).use { doc ->
                    val sourceCount = doc.numberOfPages
                    if (plan.pageCount != sourceCount) {
                        throw IOException("PDF edit plan does not match this document")
                    }
                    val operations = plan.toOperations()
                    for (op in operations) {
                        if (op.originalIndex !in 0 until sourceCount) {
                            throw IOException("Page index out of range: ${op.originalIndex}")
                        }
                    }
                    val originalPages = (0 until sourceCount).map { doc.getPage(it) }
                    val selected = operations.map { op -> originalPages[op.originalIndex] to op.rotationDelta }
                    // Inheritable attributes (Resources/MediaBox/CropBox/Rotate) must be copied
                    // onto each kept page before it is moved to the root page tree node.
                    for ((page, _) in selected) materializeInheritedAttributes(page)
                    val tree = doc.pages
                    val rootKids = tree.cosObject.getCOSArray(COSName.KIDS)
                    while (doc.numberOfPages > 0) tree.remove(0)
                    // Drop intermediate /Pages nodes left empty by the removals.
                    if (rootKids != null) {
                        while (rootKids.size() > 0) rootKids.remove(0)
                    }
                    for ((page, delta) in selected) {
                        val targetRotation = rotatedDegrees(page.rotation, delta)
                        tree.add(page)
                        page.rotation = targetRotation
                    }
                    if (doc.numberOfPages != selected.size) {
                        throw IOException("PDF page edit produced an unexpected page count")
                    }
                    doc.save(output)
                }
            }
        } finally {
            PdfBoxMemory.deleteRecursively(tempDir)
        }
    }

    private fun materializeInheritedAttributes(page: PDPage) {
        val dict = page.cosObject
        for (key in INHERITABLE_KEYS) {
            if (dict.containsKey(key)) continue
            val inherited = runCatching { PDPageTree.getInheritableAttribute(dict, key) }.getOrNull() ?: continue
            dict.setItem(key, inherited)
        }
    }

    private fun rotatedDegrees(baseRotation: Int, delta: Int): Int {
        val base = PdfPageGeometry.normalizeRotation(baseRotation)
        return (base + PdfEditPlan.normalizeDelta(delta)) % 360
    }

    private val INHERITABLE_KEYS = arrayOf(
        COSName.RESOURCES,
        COSName.MEDIA_BOX,
        COSName.CROP_BOX,
        COSName.ROTATE,
    )
}
