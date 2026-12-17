package com.opennote.canvas.core

import kotlinx.serialization.Serializable

@Serializable
data class ExportManifest(
    val schemaVersion: Int = ExportFormat.SCHEMA_VERSION,
    val libraryId: String = "library",
    val rendererVersion: String = "1",
    val notebooks: List<ManifestNotebook> = emptyList(),
    val createdAt: String = "",
)

@Serializable
data class ManifestNotebook(
    val id: String,
    val title: String = "",
    val orderKey: String = "",
    val sections: List<ManifestSection> = emptyList(),
)

@Serializable
data class ManifestSection(
    val id: String,
    val title: String = "",
    val orderKey: String = "",
    val pages: List<ManifestPage> = emptyList(),
)

@Serializable
data class ManifestPage(
    val id: String,
    val title: String = "",
    val orderKey: String = "",
)

/** notebooks/<id>/notebook.json */
@Serializable
data class NotebookDocument(
    val schemaVersion: Int = ExportFormat.SCHEMA_VERSION,
    val id: String,
    val title: String = "",
    val orderKey: String = "",
    val sections: List<SectionDocument> = emptyList(),
    val tags: List<String> = emptyList(),
    val createdAt: String = "",
    val updatedAt: String = "",
    val revision: Revision = Revision(),
    val deleted: Boolean = false,
)

@Serializable
data class SectionDocument(
    val id: String,
    val title: String = "",
    val orderKey: String = "",
    val pageOrder: List<String> = emptyList(),
    val revision: Revision = Revision(),
    val deleted: Boolean = false,
)

@Serializable
data class LayerDocument(
    val id: String,
    val name: String = "",
    val z: String = "0",
    val visible: Boolean = true,
    val locked: Boolean = false,
)

/** pages/<pageId>/page.json */
@Serializable
data class PageDocument(
    val schemaVersion: Int = ExportFormat.SCHEMA_VERSION,
    val id: String,
    val sectionId: String = "",
    val title: String = "",
    val orderKey: String = "",
    val backgroundAssetId: String? = null,
    val width: Long = 0L,
    val height: Long = 0L,
    val layers: List<LayerDocument> = emptyList(),
    val background: String = "none",
    val objects: List<CanvasObject> = emptyList(),
    val assets: List<AssetRef> = emptyList(),
    val rendererVersion: String = "1",
    val revision: Revision = Revision(),
    val deleted: Boolean = false,
)

/** Result of importing a SPEC-001 library directory. */
class ImportedLibrary(
    val manifest: ExportManifest,
    val notebooks: List<CanvasNotebook>,
    val assets: Map<String, ByteArray> = emptyMap(),
    val ink: Map<String, ByteArray> = emptyMap(),
    val thumbs: Map<String, ByteArray> = emptyMap(),
) {
    val state: MaterializedState
        get() = MaterializedState(notebooks = notebooks)
}

/**
 * SPEC-001 library directory export/import:
 * ```
 * library/
 *   manifest.json
 *   notebooks/<notebookId>/notebook.json
 *   pages/<pageId>/page.json
 *   pages/<pageId>/ink/<sha256>.pb.zst
 *   assets/<sha256>
 *   thumbs/<pageId>.webp
 * ```
 */
object ExportFormat {
    const val SCHEMA_VERSION = 1
    const val MANIFEST_FILE = "manifest.json"
    const val NOTEBOOKS_DIR = "notebooks"
    const val PAGES_DIR = "pages"
    const val ASSETS_DIR = "assets"
    const val INK_DIR = "ink"
    const val THUMBS_DIR = "thumbs"

    fun sha256(bytes: ByteArray): String = sha256Hex(bytes)

    /**
     * Exports [state] into a SPEC-001 library directory rooted at [targetDir].
     *
     * @param assets map of sha256 -> raw bytes, written to `assets/<sha256>`.
     * @param ink map of key -> bytes where key is `<pageId>/<sha256>` (or plain sha256,
     *   written under the first exported page), stored at `pages/<pageId>/ink/<sha256>.pb.zst`.
     * @param thumbs map of pageId -> image bytes, written to `thumbs/<pageId>.webp`.
     */
    fun export(
        state: MaterializedState,
        targetDir: String,
        libraryId: String = "library",
        assets: Map<String, ByteArray> = emptyMap(),
        ink: Map<String, ByteArray> = emptyMap(),
        thumbs: Map<String, ByteArray> = emptyMap(),
        rendererVersion: String = "1",
        createdAt: String = "",
    ): ExportManifest = export(state.notebooks, targetDir, libraryId, assets, ink, thumbs, rendererVersion, createdAt)

    fun export(
        notebooks: List<CanvasNotebook>,
        targetDir: String,
        libraryId: String = "library",
        assets: Map<String, ByteArray> = emptyMap(),
        ink: Map<String, ByteArray> = emptyMap(),
        thumbs: Map<String, ByteArray> = emptyMap(),
        rendererVersion: String = "1",
        createdAt: String = "",
    ): ExportManifest {
        PlatformFs.mkdirs(targetDir)

        val manifestNotebooks = mutableListOf<ManifestNotebook>()
        var firstPageId: String? = null
        for (nb in notebooks) {
            val manifestSections = mutableListOf<ManifestSection>()
            var nbHasPage = false
            for (sec in nb.sections) {
                val manifestPages = mutableListOf<ManifestPage>()
                for (page in sec.pages) {
                    if (firstPageId == null) firstPageId = page.id
                    nbHasPage = true
                    manifestPages.add(ManifestPage(id = page.id, title = page.title, orderKey = page.orderKey))
                }
                manifestSections.add(
                    ManifestSection(id = sec.id, title = sec.title, orderKey = sec.orderKey, pages = manifestPages)
                )
            }
            manifestNotebooks.add(
                ManifestNotebook(id = nb.id, title = nb.title, orderKey = nb.orderKey, sections = manifestSections)
            )
            if (nbHasPage) writeNotebook(nb, targetDir, rendererVersion)
        }

        val manifest = ExportManifest(
            schemaVersion = SCHEMA_VERSION,
            libraryId = libraryId,
            rendererVersion = rendererVersion,
            notebooks = manifestNotebooks,
            createdAt = createdAt,
        )
        writeText(joinPath(targetDir, MANIFEST_FILE), CanvasJson.encodeToString(ExportManifest.serializer(), manifest))

        for (nb in notebooks) {
            for (sec in nb.sections) {
                for (page in sec.pages) {
                    writePage(page, targetDir, rendererVersion)
                }
            }
        }

        for ((key, bytes) in assets) {
            val sha = if (key.length == 64) key.lowercase() else sha256Hex(bytes)
            writeBytes(joinPath(targetDir, ASSETS_DIR, sha), bytes)
        }

        for ((key, bytes) in ink) {
            val pageId: String
            val sha: String
            if (key.contains('/')) {
                pageId = key.substringBefore('/')
                sha = key.substringAfter('/').removeSuffix(".pb.zst")
            } else {
                pageId = firstPageId ?: continue
                sha = key.removeSuffix(".pb.zst")
            }
            writeBytes(joinPath(targetDir, PAGES_DIR, pageId, INK_DIR, "$sha.pb.zst"), bytes)
        }

        for ((pageId, bytes) in thumbs) {
            writeBytes(joinPath(targetDir, THUMBS_DIR, "$pageId.webp"), bytes)
        }

        return manifest
    }

    fun import(targetDir: String): ImportedLibrary {
        val manifestPath = joinPath(targetDir, MANIFEST_FILE)
        val manifest = if (PlatformFs.exists(manifestPath)) {
            CanvasJson.decodeFromString(ExportManifest.serializer(), readText(manifestPath))
        } else {
            ExportManifest()
        }

        val notebooks = mutableListOf<CanvasNotebook>()
        for (mn in manifest.notebooks) {
            val nbDir = joinPath(targetDir, NOTEBOOKS_DIR, mn.id)
            val nbDocPath = joinPath(nbDir, "notebook.json")
            val nbDoc = if (PlatformFs.exists(nbDocPath)) {
                CanvasJson.decodeFromString(NotebookDocument.serializer(), readText(nbDocPath))
            } else {
                NotebookDocument(id = mn.id, title = mn.title, orderKey = mn.orderKey)
            }
            val sections = mutableListOf<CanvasSection>()
            val msById = mn.sections.associateBy { it.id }
            for (sDoc in nbDoc.sections) {
                val ms = msById[sDoc.id]
                val pageIds = sDoc.pageOrder.ifEmpty { ms?.pages?.map { it.id } ?: emptyList() }
                val pages = mutableListOf<CanvasPage>()
                for (pid in pageIds) {
                    val pagePath = joinPath(targetDir, PAGES_DIR, pid, "page.json")
                    if (!PlatformFs.exists(pagePath)) continue
                    val pDoc = CanvasJson.decodeFromString(PageDocument.serializer(), readText(pagePath))
                    pages.add(
                        CanvasPage(
                            id = pDoc.id,
                            sectionId = pDoc.sectionId.ifEmpty { sDoc.id },
                            title = pDoc.title,
                            orderKey = pDoc.orderKey,
                            backgroundAssetId = pDoc.backgroundAssetId,
                            width = pDoc.width,
                            height = pDoc.height,
                            objects = pDoc.objects,
                            revision = pDoc.revision,
                            deleted = pDoc.deleted,
                        )
                    )
                }
                sections.add(
                    CanvasSection(
                        id = sDoc.id,
                        canvasId = nbDoc.id,
                        title = sDoc.title,
                        orderKey = sDoc.orderKey,
                        pages = pages,
                        revision = sDoc.revision,
                        deleted = sDoc.deleted,
                    )
                )
            }
            notebooks.add(
                CanvasNotebook(
                    id = nbDoc.id,
                    title = nbDoc.title,
                    sections = sections,
                    revision = nbDoc.revision,
                    deleted = nbDoc.deleted,
                    orderKey = nbDoc.orderKey,
                )
            )
        }

        val assets = mutableMapOf<String, ByteArray>()
        val assetsDir = joinPath(targetDir, ASSETS_DIR)
        if (PlatformFs.isDirectory(assetsDir)) {
            for (name in PlatformFs.list(assetsDir).sorted()) {
                val p = joinPath(assetsDir, name)
                if (!PlatformFs.isDirectory(p)) assets[name] = PlatformFs.readBytes(p)
            }
        }

        val ink = mutableMapOf<String, ByteArray>()
        val pagesDir = joinPath(targetDir, PAGES_DIR)
        if (PlatformFs.isDirectory(pagesDir)) {
            for (pageId in PlatformFs.list(pagesDir).sorted()) {
                val inkDir = joinPath(pagesDir, pageId, INK_DIR)
                if (!PlatformFs.isDirectory(inkDir)) continue
                for (name in PlatformFs.list(inkDir).sorted()) {
                    val p = joinPath(inkDir, name)
                    if (!PlatformFs.isDirectory(p)) ink["$pageId/${name.removeSuffix(".pb.zst")}"] = PlatformFs.readBytes(p)
                }
            }
        }

        val thumbs = mutableMapOf<String, ByteArray>()
        val thumbsDir = joinPath(targetDir, THUMBS_DIR)
        if (PlatformFs.isDirectory(thumbsDir)) {
            for (name in PlatformFs.list(thumbsDir).sorted()) {
                val p = joinPath(thumbsDir, name)
                if (!PlatformFs.isDirectory(p)) thumbs[name.removeSuffix(".webp")] = PlatformFs.readBytes(p)
            }
        }

        return ImportedLibrary(
            manifest = manifest,
            notebooks = notebooks,
            assets = assets,
            ink = ink,
            thumbs = thumbs,
        )
    }

    private fun writeNotebook(nb: CanvasNotebook, targetDir: String, rendererVersion: String) {
        val doc = NotebookDocument(
            schemaVersion = SCHEMA_VERSION,
            id = nb.id,
            title = nb.title,
            orderKey = nb.orderKey,
            sections = nb.sections.map { sec ->
                SectionDocument(
                    id = sec.id,
                    title = sec.title,
                    orderKey = sec.orderKey,
                    pageOrder = sec.pages.map { it.id },
                    revision = sec.revision,
                    deleted = sec.deleted,
                )
            },
            revision = nb.revision,
            deleted = nb.deleted,
        )
        val path = joinPath(targetDir, NOTEBOOKS_DIR, nb.id, "notebook.json")
        writeText(path, CanvasJson.encodeToString(NotebookDocument.serializer(), doc))
    }

    private fun writePage(page: CanvasPage, targetDir: String, rendererVersion: String) {
        val assets = page.objects.mapNotNull { it.asset }.distinctBy { it.sha256 }
        val doc = PageDocument(
            schemaVersion = SCHEMA_VERSION,
            id = page.id,
            sectionId = page.sectionId,
            title = page.title,
            orderKey = page.orderKey,
            backgroundAssetId = page.backgroundAssetId,
            width = page.width,
            height = page.height,
            layers = listOf(LayerDocument(id = "ink", name = "Ink")),
            background = page.backgroundAssetId?.let { "asset:$it" } ?: "none",
            objects = sortObjectsByZ(page.objects),
            assets = assets,
            rendererVersion = rendererVersion,
            revision = page.revision,
            deleted = page.deleted,
        )
        val path = joinPath(targetDir, PAGES_DIR, page.id, "page.json")
        writeText(path, CanvasJson.encodeToString(PageDocument.serializer(), doc))
    }

    private fun writeText(path: String, text: String) {
        writeBytes(path, text.encodeToByteArray())
    }

    private fun writeBytes(path: String, bytes: ByteArray) {
        val parent = path.substringBeforeLast('/', "")
        if (parent.isNotEmpty()) PlatformFs.mkdirs(parent)
        PlatformFs.writeBytes(path, bytes)
    }

    private fun readText(path: String): String = PlatformFs.readBytes(path).decodeToString()
}
