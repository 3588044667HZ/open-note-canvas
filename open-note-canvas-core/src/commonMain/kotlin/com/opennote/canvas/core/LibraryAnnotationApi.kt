package com.opennote.canvas.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
data class LibraryAnnotation(
    val id: String = "",
    val fileId: String = "",
    val sha256: String = "",
    val kind: String = "highlight",
    val pageIndex: Int = 0,
    val anchor: JsonObject = JsonObject(emptyMap()),
    val quote: String = "",
    val note: String = "",
    val color: String = "#FFD85A",
    val opacity: Double = 1.0,
    val width: Double = 2.5,
    val rev: Int = 1,
    val createdAt: String = "",
    val updatedAt: String = "",
)

@Serializable
data class LibraryAnnotationsResult(
    val sha256: String = "",
    val annotations: List<LibraryAnnotation> = emptyList(),
)

@Serializable
data class LibraryAnnotationDeleteResult(
    val id: String = "",
    val deletedAt: String? = null,
    val rev: Int = 1,
)

@Serializable
data class LibraryAnnotationsClearResult(val removed: Int = 0)

object AnnotationKinds {
    const val HIGHLIGHT = "highlight"
    const val UNDERLINE = "underline"
    const val STRIKEOUT = "strikeout"
    const val INK = "ink"
    const val NOTE = "note"
    const val BOOKMARK = "bookmark"
}
