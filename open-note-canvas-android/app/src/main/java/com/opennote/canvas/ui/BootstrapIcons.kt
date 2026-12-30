package com.opennote.canvas.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import com.opennote.canvas.R

/** Bootstrap Icons v1.13.1 (MIT) bundled as a font resource. */
val BootstrapIconsFontFamily: FontFamily = FontFamily(
    Font(R.font.bootstrap_icons, weight = FontWeight.Normal),
)

/** Codepoints from bootstrap-icons.css (v1.13.1). */
object Bi {
    const val LIST: String = "\uF479" // bi-list
    const val LIST_UL: String = "\uF478" // bi-list-ul
    const val LIST_OL: String = "\uF475" // bi-list-ol
    const val LIST_NESTED: String = "\uF474" // bi-list-nested
    const val LIST_STARS: String = "\uF476" // bi-list-stars
    const val JOURNAL_TEXT: String = "\uF444" // bi-journal-text
    const val JOURNAL: String = "\uF446" // bi-journal
    const val X_LG: String = "\uF659" // bi-x-lg
    const val CHEVRON_LEFT: String = "\uF284" // bi-chevron-left
    const val CHEVRON_RIGHT: String = "\uF285" // bi-chevron-right
    const val CHEVRON_DOWN: String = "\uF282" // bi-chevron-down
    const val CHEVRON_UP: String = "\uF286" // bi-chevron-up
    const val ARROW_REPEAT: String = "\uF130" // bi-arrow-repeat
    const val ARROW_CLOCKWISE: String = "\uF116" // bi-arrow-clockwise
    const val ARROW_COUNTERCLOCKWISE: String = "\uF117" // bi-arrow-counterclockwise
    const val PENCIL: String = "\uF4CB" // bi-pencil
    const val PENCIL_FILL: String = "\uF4C9" // bi-pencil-fill
    const val PENCIL_SQUARE: String = "\uF4CA" // bi-pencil-square
    const val VECTOR_PEN: String = "\uF604" // bi-vector-pen
    const val PEN_FILL: String = "\uF4C7" // bi-pen-fill
    const val ERASER: String = "\uF331" // bi-eraser
    const val ERASER_FILL: String = "\uF330" // bi-eraser-fill
    const val TYPE: String = "\uF5F7" // bi-type
    const val FONTS: String = "\uF3DA" // bi-fonts
    const val STICKY: String = "\uF58D" // bi-sticky
    const val STICKY_FILL: String = "\uF58C" // bi-sticky-fill
    const val TABLE: String = "\uF5AA" // bi-table
    const val CHECK_SQUARE: String = "\uF26D" // bi-check-square
    const val UI_CHECKS: String = "\uF5F9" // bi-ui-checks
    const val CHECK2_SQUARE: String = "\uF271" // bi-check2-square
    const val SQUARE: String = "\uF584" // bi-square
    const val CIRCLE: String = "\uF28A" // bi-circle
    const val SLASH: String = "\uF56A" // bi-slash
    const val SLASH_LG: String = "\uF657" // bi-slash-lg
    const val ARROW_UP_RIGHT: String = "\uF144" // bi-arrow-up-right
    const val TRIANGLE: String = "\uF5E5" // bi-triangle
    const val DIAMOND: String = "\uF2F1" // bi-diamond
    const val DIAMOND_FILL: String = "\uF2EF" // bi-diamond-fill
    const val STAR: String = "\uF588" // bi-star
    const val STAR_FILL: String = "\uF586" // bi-star-fill
    const val CURSOR: String = "\uF2E3" // bi-cursor
    const val CURSOR_FILL: String = "\uF2E1" // bi-cursor-fill
    const val MOUSE: String = "\uF499" // bi-mouse
    const val ARROWS_MOVE: String = "\uF14E" // bi-arrows-move
    const val HAND_INDEX: String = "\uF403" // bi-hand-index
    const val IMAGE: String = "\uF42A" // bi-image
    const val FILE_EARMARK_PDF: String = "\uF63E" // bi-file-earmark-pdf
    const val FILE_EARMARK_TEXT: String = "\uF38B" // bi-file-earmark-text
    const val FILE_TEXT: String = "\uF3B9" // bi-file-text
    const val TRASH: String = "\uF5DE" // bi-trash
    const val PLUS_LG: String = "\uF64D" // bi-plus-lg
    const val PLUS: String = "\uF4FE" // bi-plus
    const val DASH: String = "\uF2EA" // bi-dash
    const val ARROWS_ANGLE_CONTRACT: String = "\uF149" // bi-arrows-angle-contract
    const val ARROWS_ANGLE_EXPAND: String = "\uF14A" // bi-arrows-angle-expand
    const val ASPECT_RATIO: String = "\uF150" // bi-aspect-ratio
    const val FULLSCREEN: String = "\uF3DF" // bi-fullscreen
    const val FULLSCREEN_EXIT: String = "\uF3DE" // bi-fullscreen-exit
    const val TYPE_BOLD: String = "\uF5F0" // bi-type-bold
    const val TYPE_ITALIC: String = "\uF5F4" // bi-type-italic
    const val TYPE_UNDERLINE: String = "\uF5F6" // bi-type-underline
    const val ICON_123: String = "\uF67F" // bi-123
    const val PALETTE: String = "\uF4B1" // bi-palette
    const val BOOKMARK: String = "\uF1A2" // bi-bookmark
    const val BOOKMARKS: String = "\uF1A4" // bi-bookmarks
    const val BODY_TEXT: String = "\uF683" // bi-body-text
    const val TEXT_LEFT: String = "\uF5C7" // bi-text-left
    const val LAYOUT_SIDEBAR_INSET: String = "\uF45D" // bi-layout-sidebar-inset
    const val DOWNLOAD: String = "\uF30A" // bi-download
    const val ARROW_LEFT: String = "\uF12F" // bi-arrow-left
    const val BOX_ARROW_UP_RIGHT: String = "\uF1C5" // bi-box-arrow-up-right
    const val ZOOM_IN: String = "\uF62C" // bi-zoom-in
    const val ZOOM_OUT: String = "\uF62D" // bi-zoom-out
    const val BOUNDING_BOX: String = "\uF1B6" // bi-bounding-box
    const val BRUSH: String = "\uF1D8" // bi-brush
    const val BRUSH_FILL: String = "\uF1D7" // bi-brush-fill
    const val HIGHLIGHTER: String = "\uF7F8" // bi-highlighter
    const val TYPE_STRIKETHROUGH: String = "\uF5F5" // bi-type-strikethrough
    const val BOOKMARK_FILL: String = "\uF199" // bi-bookmark-fill
    const val GRID: String = "\uF3FC" // bi-grid
    const val THREE_DOTS_VERTICAL: String = "\uF5D3" // bi-three-dots-vertical
    const val EYE: String = "\uF341" // bi-eye
    const val CIRCLE_FILL: String = "\uF287" // bi-circle-fill
    const val INPUT_CURSOR: String = "\uF436" // bi-input-cursor
    const val INPUT_CURSOR_TEXT: String = "\uF435" // bi-input-cursor-text
    const val TEXTAREA: String = "\uF5CC" // bi-textarea
    const val CARD_LIST: String = "\uF227" // bi-card-list
    const val CARD_CHECKLIST: String = "\uF224" // bi-card-checklist
    const val COLLECTION: String = "\uF2CC" // bi-collection
    const val FILE_EARMARK_RICHTEXT: String = "\uF383" // bi-file-earmark-richtext
    const val MARKDOWN: String = "\uF481" // bi-markdown
    const val FILETYPE_MD: String = "\uF750" // bi-filetype-md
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
            lineHeight = size,
            maxLines = 1,
            softWrap = false,
            textAlign = TextAlign.Center,
        )
    }
}
