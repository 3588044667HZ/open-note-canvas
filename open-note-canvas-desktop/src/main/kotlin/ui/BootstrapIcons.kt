package ui

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

/** Bootstrap Icons v1.13.1 (MIT) bundled as a font resource (`fonts/bootstrap-icons.ttf`). */
val BootstrapIconsFontFamily: FontFamily by lazy {
    FontFamily(Font(resource = "fonts/bootstrap-icons.ttf", weight = FontWeight.Normal))
}

/** Codepoints from bootstrap-icons.css (v1.13.1); verified against the bundled TTF. */
object Bi {
    const val LIST: String = "\uF479" // bi-list
    const val LIST_UL: String = "\uF478" // bi-list-ul
    const val LIST_OL: String = "\uF475" // bi-list-ol
    const val LIST_NESTED: String = "\uF474" // bi-list-nested
    const val X_LG: String = "\uF659" // bi-x-lg
    const val CHEVRON_LEFT: String = "\uF284" // bi-chevron-left
    const val CHEVRON_RIGHT: String = "\uF285" // bi-chevron-right
    const val CHEVRON_DOWN: String = "\uF282" // bi-chevron-down
    const val CHEVRON_UP: String = "\uF286" // bi-chevron-up
    const val CARET_DOWN_FILL: String = "\uF229" // bi-caret-down-fill
    const val CARET_UP_FILL: String = "\uF235" // bi-caret-up-fill
    const val ARROW_LEFT: String = "\uF12F" // bi-arrow-left
    const val ARROW_REPEAT: String = "\uF130" // bi-arrow-repeat
    const val ARROW_CLOCKWISE: String = "\uF116" // bi-arrow-clockwise
    const val ARROW_COUNTERCLOCKWISE: String = "\uF117" // bi-arrow-counterclockwise
    const val LAYOUT_SIDEBAR_INSET: String = "\uF45D" // bi-layout-sidebar-inset
    const val LAYOUT_SIDEBAR_INSET_REVERSE: String = "\uF45C" // bi-layout-sidebar-inset-reverse
    const val ZOOM_IN: String = "\uF62C" // bi-zoom-in
    const val ZOOM_OUT: String = "\uF62D" // bi-zoom-out
    const val ARROWS_ANGLE_CONTRACT: String = "\uF149" // bi-arrows-angle-contract
    const val VECTOR_PEN: String = "\uF604" // bi-vector-pen
    const val PEN_FILL: String = "\uF4C7" // bi-pen-fill
    const val PENCIL: String = "\uF4CB" // bi-pencil
    const val PENCIL_FILL: String = "\uF4C9" // bi-pencil-fill
    const val PENCIL_SQUARE: String = "\uF4CA" // bi-pencil-square
    const val BRUSH: String = "\uF1D8" // bi-brush
    const val HIGHLIGHTER: String = "\uF7F8" // bi-highlighter
    const val CURSOR: String = "\uF2E3" // bi-cursor
    const val CURSOR_FILL: String = "\uF2E1" // bi-cursor-fill
    const val ERASER: String = "\uF331" // bi-eraser
    const val ERASER_FILL: String = "\uF330" // bi-eraser-fill
    const val TYPE: String = "\uF5F7" // bi-type
    const val TYPE_BOLD: String = "\uF5F0" // bi-type-bold
    const val TYPE_ITALIC: String = "\uF5F4" // bi-type-italic
    const val TYPE_UNDERLINE: String = "\uF5F6" // bi-type-underline
    const val TYPE_H1: String = "\uF5F1" // bi-type-h1
    const val TYPE_H2: String = "\uF5F2" // bi-type-h2
    const val TYPE_H3: String = "\uF5F3" // bi-type-h3
    const val STICKY: String = "\uF58D" // bi-sticky
    const val STICKY_FILL: String = "\uF58C" // bi-sticky-fill
    const val BOUNDING_BOX: String = "\uF1B6" // bi-bounding-box
    const val SQUARE: String = "\uF584" // bi-square
    const val CIRCLE: String = "\uF28A" // bi-circle
    const val SLASH: String = "\uF56A" // bi-slash
    const val TRIANGLE: String = "\uF5E5" // bi-triangle
    const val DIAMOND: String = "\uF2F1" // bi-diamond
    const val DIAMOND_FILL: String = "\uF2EF" // bi-diamond-fill
    const val STAR: String = "\uF588" // bi-star
    const val STAR_FILL: String = "\uF586" // bi-star-fill
    const val ARROW_UP_RIGHT: String = "\uF144" // bi-arrow-up-right
    const val DASH: String = "\uF2EA" // bi-dash
    const val TABLE: String = "\uF5AA" // bi-table
    const val CHECK2_SQUARE: String = "\uF271" // bi-check2-square
    const val UI_CHECKS: String = "\uF5F9" // bi-ui-checks
    const val CHECK_LG: String = "\uF633" // bi-check-lg
    const val CHECK: String = "\uF26E" // bi-check
    const val HAND_INDEX: String = "\uF403" // bi-hand-index
    const val MOUSE: String = "\uF499" // bi-mouse
    const val IMAGE: String = "\uF42A" // bi-image
    const val FILE_EARMARK_PDF: String = "\uF63E" // bi-file-earmark-pdf
    const val FILE_EARMARK_ZIP: String = "\uF391" // bi-file-earmark-zip
    const val FILE_EARMARK_ARROW_DOWN: String = "\uF356" // bi-file-earmark-arrow-down
    const val FILE_EARMARK_ARROW_UP: String = "\uF358" // bi-file-earmark-arrow-up
    const val FILE_EARMARK_TEXT: String = "\uF38B" // bi-file-earmark-text
    const val FILE_EARMARK_RICHTEXT: String = "\uF383" // bi-file-earmark-richtext
    const val FILE_EARMARK_IMAGE: String = "\uF36D" // bi-file-earmark-image
    const val MARKDOWN: String = "\uF481" // bi-markdown
    const val FILETYPE_MD: String = "\uF750" // bi-filetype-md
    const val TRASH: String = "\uF5DE" // bi-trash
    const val TRASH_FILL: String = "\uF5DD" // bi-trash-fill
    const val PLUS_LG: String = "\uF64D" // bi-plus-lg
    const val PLUS: String = "\uF4FE" // bi-plus
    const val DOWNLOAD: String = "\uF30A" // bi-download
    const val UPLOAD: String = "\uF603" // bi-upload
    const val FULLSCREEN: String = "\uF3DF" // bi-fullscreen
    const val FULLSCREEN_EXIT: String = "\uF3DE" // bi-fullscreen-exit
    const val PALETTE: String = "\uF4B1" // bi-palette
    const val BOOKMARK: String = "\uF1A2" // bi-bookmark
    const val BOOKMARK_FILL: String = "\uF199" // bi-bookmark-fill
    const val QUESTION_CIRCLE: String = "\uF505" // bi-question-circle
    const val INFO_CIRCLE: String = "\uF431" // bi-info-circle
    const val EYE: String = "\uF341" // bi-eye
    const val EYE_SLASH: String = "\uF340" // bi-eye-slash
    const val X_CIRCLE: String = "\uF623" // bi-x-circle
    const val FOLDER2_OPEN: String = "\uF3D8" // bi-folder2-open
    const val SAVE: String = "\uF525" // bi-save

    /** Every icon defined above; used by selftest to verify glyph coverage in the bundled font. */
    val all: List<Pair<String, String>> = listOf(
        "list" to LIST, "list-ul" to LIST_UL, "list-ol" to LIST_OL, "list-nested" to LIST_NESTED,
        "x-lg" to X_LG, "chevron-left" to CHEVRON_LEFT, "chevron-right" to CHEVRON_RIGHT,
        "chevron-down" to CHEVRON_DOWN, "chevron-up" to CHEVRON_UP,
        "caret-down-fill" to CARET_DOWN_FILL, "caret-up-fill" to CARET_UP_FILL,
        "arrow-left" to ARROW_LEFT, "arrow-repeat" to ARROW_REPEAT,
        "arrow-clockwise" to ARROW_CLOCKWISE, "arrow-counterclockwise" to ARROW_COUNTERCLOCKWISE,
        "layout-sidebar-inset" to LAYOUT_SIDEBAR_INSET, "layout-sidebar-inset-reverse" to LAYOUT_SIDEBAR_INSET_REVERSE,
        "zoom-in" to ZOOM_IN, "zoom-out" to ZOOM_OUT,
        "arrows-angle-contract" to ARROWS_ANGLE_CONTRACT,
        "vector-pen" to VECTOR_PEN, "pen-fill" to PEN_FILL, "pencil" to PENCIL,
        "pencil-fill" to PENCIL_FILL, "pencil-square" to PENCIL_SQUARE, "brush" to BRUSH,
        "highlighter" to HIGHLIGHTER, "cursor" to CURSOR, "cursor-fill" to CURSOR_FILL,
        "eraser" to ERASER, "eraser-fill" to ERASER_FILL, "type" to TYPE,
        "type-bold" to TYPE_BOLD, "type-italic" to TYPE_ITALIC, "type-underline" to TYPE_UNDERLINE,
        "type-h1" to TYPE_H1, "type-h2" to TYPE_H2, "type-h3" to TYPE_H3,
        "sticky" to STICKY, "sticky-fill" to STICKY_FILL, "bounding-box" to BOUNDING_BOX,
        "square" to SQUARE, "circle" to CIRCLE, "slash" to SLASH, "triangle" to TRIANGLE,
        "diamond" to DIAMOND, "diamond-fill" to DIAMOND_FILL, "star" to STAR, "star-fill" to STAR_FILL,
        "arrow-up-right" to ARROW_UP_RIGHT, "dash" to DASH, "table" to TABLE,
        "check2-square" to CHECK2_SQUARE, "ui-checks" to UI_CHECKS, "check-lg" to CHECK_LG, "check" to CHECK,
        "hand-index" to HAND_INDEX, "mouse" to MOUSE, "image" to IMAGE,
        "file-earmark-pdf" to FILE_EARMARK_PDF, "file-earmark-zip" to FILE_EARMARK_ZIP,
        "file-earmark-arrow-down" to FILE_EARMARK_ARROW_DOWN, "file-earmark-arrow-up" to FILE_EARMARK_ARROW_UP,
        "file-earmark-text" to FILE_EARMARK_TEXT, "file-earmark-richtext" to FILE_EARMARK_RICHTEXT,
        "file-earmark-image" to FILE_EARMARK_IMAGE, "markdown" to MARKDOWN, "filetype-md" to FILETYPE_MD,
        "trash" to TRASH, "trash-fill" to TRASH_FILL, "plus-lg" to PLUS_LG, "plus" to PLUS,
        "download" to DOWNLOAD, "upload" to UPLOAD, "fullscreen" to FULLSCREEN, "fullscreen-exit" to FULLSCREEN_EXIT,
        "palette" to PALETTE, "bookmark" to BOOKMARK, "bookmark-fill" to BOOKMARK_FILL,
        "question-circle" to QUESTION_CIRCLE, "info-circle" to INFO_CIRCLE, "eye" to EYE, "eye-slash" to EYE_SLASH,
        "x-circle" to X_CIRCLE, "folder2-open" to FOLDER2_OPEN, "save" to SAVE,
    )
}

@Composable
fun BiIcon(
    icon: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: TextUnit = 20.sp,
) {
    val a11y = if (contentDescription != null) {
        Modifier.semantics { this.contentDescription = contentDescription }
    } else {
        Modifier
    }
    Box(modifier = modifier.then(a11y), contentAlignment = Alignment.Center) {
        Text(
            text = icon,
            color = tint,
            fontFamily = BootstrapIconsFontFamily,
            fontWeight = FontWeight.Normal,
            fontSize = size,
            maxLines = 1,
            softWrap = false,
            textAlign = TextAlign.Center,
        )
    }
}
