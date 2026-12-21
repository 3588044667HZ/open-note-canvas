package data

import com.opennote.canvas.core.ApiCode
import com.opennote.canvas.core.ApiException
import com.opennote.canvas.core.LibraryFile
import com.opennote.canvas.core.effectivePreviewKind
import kotlin.math.roundToLong

const val MAX_PDF_IMPORT_PAGES = 100
const val PDF_IMPORT_SECTION_TITLE = "PDF"
const val IMPORTED_PDF_DEFAULT_TITLE = "Imported PDF"
const val PDF_WORLD_UNITS_PER_PIXEL = 0.75f

data class PdfImportPlan(
    val totalPages: Int,
    val importPages: Int,
    val truncated: Boolean,
)

data class PdfImportProgress(
    val stage: String,
    val done: Int,
    val total: Int,
)

data class PdfImportUiState(
    val fileId: String,
    val fileName: String,
    val stage: String,
    val fraction: Float? = null,
    val page: Int = 0,
    val totalPages: Int = 0,
)

data class PdfNotebookImportResult(
    val ok: Boolean,
    val notebookId: String? = null,
    val sectionId: String? = null,
    val firstPageId: String? = null,
    val pageIds: List<String> = emptyList(),
    val backgroundShas: List<String> = emptyList(),
    val pdfAssetSha: String? = null,
    val title: String = "",
    val importedPages: Int = 0,
    val totalPages: Int = 0,
    val truncated: Boolean = false,
    val message: String = "",
    val error: String? = null,
)

fun isPdfLibraryFile(file: LibraryFile): Boolean {
    if (file.effectivePreviewKind.trim().lowercase() == "pdf") return true
    if (file.ext.trim().trimStart('.').lowercase() == "pdf") return true
    return file.name.trim().lowercase().endsWith(".pdf")
}

fun pdfNotebookTitle(fileName: String): String {
    val trimmed = fileName.trim()
    val stripped = if (trimmed.endsWith(".pdf", ignoreCase = true)) trimmed.dropLast(4).trim() else trimmed
    return stripped.ifBlank { IMPORTED_PDF_DEFAULT_TITLE }
}

fun pdfImportPlan(totalPages: Int, maxPages: Int = MAX_PDF_IMPORT_PAGES): PdfImportPlan {
    val total = totalPages.coerceAtLeast(0)
    val cap = maxPages.coerceAtLeast(0)
    val pages = minOf(total, cap)
    return PdfImportPlan(totalPages = total, importPages = pages, truncated = total > pages)
}

fun pdfPageTitle(index: Int): String = "Page ${index + 1}"

fun pdfPageOrderKey(index: Int): String = "p-" + (index + 1).toString().padStart(6, '0')

fun pdfSectionOrderKey(): String = "s-000001"

fun pdfPageWorldSize(pixelWidth: Int, pixelHeight: Int): Pair<Long, Long> {
    val w = if (pixelWidth > 0) (pixelWidth * PDF_WORLD_UNITS_PER_PIXEL).roundToLong() else 842L
    val h = if (pixelHeight > 0) (pixelHeight * PDF_WORLD_UNITS_PER_PIXEL).roundToLong() else 595L
    return w.coerceAtLeast(1L) to h.coerceAtLeast(1L)
}

fun pdfImportSuccessMessage(title: String, importedPages: Int, totalPages: Int): String =
    if (totalPages > importedPages) {
        "Imported first $importedPages pages of $totalPages as notebook \"$title\" (limit $MAX_PDF_IMPORT_PAGES pages)"
    } else {
        "Imported $importedPages pages as notebook \"$title\""
    }

fun librarySearchErrorMessage(e: Throwable): String = when (e) {
    is ApiException -> when {
        e.code == ApiCode.UNAUTHORIZED || e.httpStatus == 401 ->
            "Session expired (401). Please pair this device again."
        !e.message.isNullOrBlank() -> e.message!!
        else -> "Cloud Library search failed (${e.code})"
    }
    is CloudPreviewTooLargeException -> e.message ?: "File is too large to preview"
    is DocxParseException -> e.message ?: "Could not parse Word document"
    else -> e.message?.takeIf { it.isNotBlank() } ?: "Cloud Library search failed: ${e.javaClass.simpleName}"
}
