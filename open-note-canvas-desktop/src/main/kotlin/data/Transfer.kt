package data

import AppPaths
import nowIsoUtc
import com.opennote.canvas.core.ApiException
import com.opennote.canvas.core.AssetRef
import com.opennote.canvas.core.CanvasClient
import com.opennote.canvas.core.CanvasJson
import com.opennote.canvas.core.CanvasNotebook
import com.opennote.canvas.core.CanvasSection
import com.opennote.canvas.core.ExportFormat
import com.opennote.canvas.core.ExportManifest
import com.opennote.canvas.core.ImportedLibrary
import com.opennote.canvas.core.LocalStore
import com.opennote.canvas.core.ObjectKind
import com.opennote.canvas.core.TreeApi
import com.opennote.canvas.core.sortObjectsByZ
import io.ktor.client.HttpClient
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

object ServerExtras {
    private fun url(baseUrl: String, path: String): String = baseUrl.trimEnd('/') + path

    private fun clientFor(baseUrl: String, token: String, http: HttpClient?): HttpClient =
        http ?: CanvasClient(baseUrl, token).httpClient

    private suspend fun readEnvelope(response: io.ktor.client.statement.HttpResponse): JsonObject {
        val status = response.status.value
        val text = response.bodyAsText()
        val root = runCatching { CanvasJson.parseToJsonElement(text).jsonObject }.getOrNull() ?: JsonObject(emptyMap())
        val code = (root["code"] as? JsonPrimitive)?.intOrNull ?: if (status in 200..299) 0 else status
        val msg = (root["msg"] as? JsonPrimitive)?.contentOrNull ?: ""
        if (status !in 200..299 || code != 0) {
            throw ApiException(code = if (code == 0) status else code, message = msg.ifBlank { "HTTP $status" }, httpStatus = status)
        }
        return root
    }

    /** GET /api/canvas/ping — validates base URL + device token. */
    suspend fun ping(baseUrl: String, token: String, http: HttpClient? = null): JsonObject {
        val client = clientFor(baseUrl, token, http)
        val response = client.get(url(baseUrl, "/api/canvas/ping")) {
            if (token.isNotBlank()) header(HttpHeaders.Authorization, "Bearer $token")
        }
        val root = readEnvelope(response)
        return (root["data"] as? JsonObject) ?: JsonObject(emptyMap())
    }

    suspend fun updateCanvas(baseUrl: String, token: String, id: String, title: String, http: HttpClient? = null) {
        val client = clientFor(baseUrl, token, http)
        val body = buildJsonObject { put("title", title) }.toString()
        val response = client.put(url(baseUrl, "/api/canvas/canvases/$id")) {
            header(HttpHeaders.Authorization, "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody(body)
        }
        readEnvelope(response)
    }

    /** PUT /api/canvas/pages/<id> with an explicit backgroundAssetId (string or null to clear). */
    suspend fun updatePageBackground(baseUrl: String, token: String, pageId: String, backgroundAssetId: String?, http: HttpClient? = null) {
        val client = clientFor(baseUrl, token, http)
        val body = buildJsonObject {
            put("backgroundAssetId", if (backgroundAssetId == null) kotlinx.serialization.json.JsonNull else JsonPrimitive(backgroundAssetId))
        }.toString()
        val response = client.put(url(baseUrl, "/api/canvas/pages/$pageId")) {
            header(HttpHeaders.Authorization, "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody(body)
        }
        readEnvelope(response)
    }

    suspend fun deleteCanvas(baseUrl: String, token: String, id: String, http: HttpClient? = null) {
        val client = clientFor(baseUrl, token, http)
        val response = client.delete(url(baseUrl, "/api/canvas/canvases/$id")) {
            header(HttpHeaders.Authorization, "Bearer $token")
        }
        readEnvelope(response)
    }

    /** Revokes the current device token on the server (best-effort unpair). */
    suspend fun revokeDevice(baseUrl: String, token: String, deviceId: String, http: HttpClient? = null) {
        val client = clientFor(baseUrl, token, http)
        val response = client.delete(url(baseUrl, "/api/devices/$deviceId")) {
            header(HttpHeaders.Authorization, "Bearer $token")
        }
        readEnvelope(response)
    }
}

/** Merges server tree entities that are unknown locally without clobbering local edits/tombstones. */
object TreeMerger {
    fun mergeMissing(store: LocalStore, remote: List<CanvasNotebook>): Int {
        if (remote.isEmpty()) return 0
        var added = 0
        val state = store.materialize(null)
        val knownNotebooks = state.notebooks.map { it.id }.toMutableSet()
        val knownSections = state.notebooks.flatMap { it.sections }.map { it.id }.toMutableSet()
        val knownPages = state.notebooks.flatMap { it.sections }.flatMap { it.pages }.map { it.id }.toMutableSet()
        for (nb in remote) {
            if (knownNotebooks.add(nb.id)) {
                store.upsertCanvas(nb.copy(sections = emptyList()))
                added++
            }
            for (sec in nb.sections) {
                if (knownSections.add(sec.id)) {
                    store.upsertSection(sec.copy(canvasId = nb.id, pages = emptyList()))
                    added++
                }
                for (page in sec.pages) {
                    if (knownPages.add(page.id)) {
                        store.upsertPage(page.copy(sectionId = sec.id, objects = emptyList()), saveObjects = false)
                        added++
                    }
                }
            }
        }
        return added
    }
}

/**
 * Reconciles the local tree with the server's tree API (creates missing entities, pushes renames,
 * soft-deletes tombstones) so a fresh device can discover everything created offline elsewhere.
 * All calls are best-effort; failures are ignored.
 */
object TreeReconciler {
    suspend fun reconcile(
        store: LocalStore,
        baseUrl: String,
        token: String,
        remote: List<CanvasNotebook>,
        http: HttpClient? = null,
    ) {
        val localState = store.materialize(null)
        val localTree = store.listTree()
        val remoteById = remote.associateBy { it.id }

        for (nb in localTree) {
            val remoteNb = remoteById[nb.id]
            if (remoteNb == null) {
                runCatching { TreeApi.createCanvas(baseUrl, token, nb.title, nb.id, http) }
                for (sec in nb.sections) {
                    runCatching { TreeApi.createSection(baseUrl, token, nb.id, sec.title, sec.id, sec.orderKey, http) }
                    for (page in sec.pages) {
                        runCatching { TreeApi.createPage(baseUrl, token, sec.id, page.title, page.id, page.orderKey, null, http) }
                    }
                }
            } else {
                if (remoteNb.title != nb.title) runCatching { ServerExtras.updateCanvas(baseUrl, token, nb.id, nb.title, http) }
                val remoteSections = remoteNb.sections.associateBy { it.id }
                for (sec in nb.sections) {
                    val remoteSec = remoteSections[sec.id]
                    if (remoteSec == null) {
                        runCatching { TreeApi.createSection(baseUrl, token, nb.id, sec.title, sec.id, sec.orderKey, http) }
                        for (page in sec.pages) {
                            runCatching { TreeApi.createPage(baseUrl, token, sec.id, page.title, page.id, page.orderKey, null, http) }
                        }
                    } else {
                        if (remoteSec.title != sec.title) runCatching { TreeApi.updateSection(baseUrl, token, sec.id, sec.title, httpClient = http) }
                        val remotePages = remoteSec.pages.associateBy { it.id }
                        for (page in sec.pages) {
                            val remotePage = remotePages[page.id]
                            if (remotePage == null) {
                                runCatching { TreeApi.createPage(baseUrl, token, sec.id, page.title, page.id, page.orderKey, null, http) }
                            } else if (remotePage.title != page.title) {
                                runCatching { TreeApi.updatePage(baseUrl, token, page.id, title = page.title, httpClient = http) }
                            }
                        }
                    }
                }
            }
        }

        // push local tombstones for entities still present in the remote tree
        for (nb in remote) {
            val localNb = localState.notebook(nb.id) ?: continue
            if (localNb.deleted) {
                runCatching { ServerExtras.deleteCanvas(baseUrl, token, nb.id, http) }
                continue
            }
            for (sec in nb.sections) {
                val localSec = localState.section(sec.id) ?: continue
                if (localSec.deleted) {
                    runCatching { TreeApi.deleteSection(baseUrl, token, sec.id, http) }
                    continue
                }
                for (page in sec.pages) {
                    val localPage = localState.page(page.id) ?: continue
                    if (localPage.deleted) {
                        runCatching { TreeApi.deletePage(baseUrl, token, page.id, http) }
                    }
                }
            }
        }
    }
}

data class ExportZipResult(
    val zipFile: File,
    val manifest: ExportManifest,
    val entryCount: Int,
    val assetCount: Int,
)

data class ImportZipResult(
    val notebookCount: Int,
    val sectionCount: Int,
    val pageCount: Int,
    val objectCount: Int,
    val assetCount: Int,
    val library: ImportedLibrary,
)

object LibraryTransfer {
    fun exportZip(
        store: LocalStore,
        assetsDir: File,
        destZip: File,
        notebookId: String? = null,
        createdAt: String = nowIsoUtc(),
        extraAssetShas: Set<String> = emptySet(),
    ): ExportZipResult {
        val state = store.materialize(null)
        var notebooks = state.notebooks.filter { !it.deleted }
        if (notebookId != null) notebooks = notebooks.filter { it.id == notebookId }
        val filtered = notebooks.map { nb ->
            nb.copy(sections = nb.sections.filter { !it.deleted }.map { sec ->
                sec.copy(pages = sec.pages.filter { !it.deleted }.map { p ->
                    p.copy(objects = sortObjectsByZ(p.objects.filter { !it.deleted }))
                })
            })
        }

        val tmp = Files.createTempDirectory("onc-export").toFile()
        try {
            val assets = LinkedHashMap<String, ByteArray>()
            val ink = LinkedHashMap<String, ByteArray>()
            val shas = LinkedHashSet<String>()
            for (nb in filtered) for (sec in nb.sections) for (page in sec.pages) {
                page.backgroundAssetId?.takeIf { it.isNotBlank() }?.let { shas += it }
                for (obj in page.objects) obj.asset?.sha256?.takeIf { it.isNotBlank() }?.let { shas += it }
                val strokes = page.objects.filter { it.kind == ObjectKind.STROKE }
                if (strokes.isNotEmpty()) {
                    val blob = strokes.joinToString(prefix = "[", postfix = "]", separator = ",") { it.payloadJson }
                        .encodeToByteArray()
                    val sha = ExportFormat.sha256(blob)
                    ink["${page.id}/$sha"] = blob
                }
            }
            // imported source assets (e.g. original PDFs linked to page backgrounds) are included too
            shas += extraAssetShas.filter { it.isNotBlank() }
            for (sha in shas) {
                val f = File(assetsDir, sha)
                if (f.exists()) assets[sha] = f.readBytes()
            }
            val manifest = ExportFormat.export(
                notebooks = filtered,
                targetDir = tmp.absolutePath,
                libraryId = "opennote-desktop-library",
                assets = assets,
                ink = ink,
                createdAt = createdAt,
            )
            destZip.parentFile?.mkdirs()
            var entries = 0
            ZipOutputStream(BufferedOutputStream(FileOutputStream(destZip))).use { zos ->
                entries = zipDirectory(tmp, "", zos)
            }
            return ExportZipResult(destZip, manifest, entries, assets.size)
        } finally {
            tmp.deleteRecursively()
        }
    }

    private fun zipDirectory(dir: File, prefix: String, zos: ZipOutputStream): Int {
        var count = 0
        val children = dir.listFiles()?.sortedBy { it.name } ?: return 0
        for (child in children) {
            val entryName = if (prefix.isEmpty()) child.name else "$prefix/${child.name}"
            if (child.isDirectory) {
                count += zipDirectory(child, entryName, zos)
            } else {
                zos.putNextEntry(ZipEntry(entryName))
                child.inputStream().use { it.copyTo(zos) }
                zos.closeEntry()
                count++
            }
        }
        return count
    }

    private fun unzipTo(zipFile: File, targetDir: File) {
        val root = targetDir.canonicalFile
        ZipInputStream(zipFile.inputStream()).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                val name = entry.name.replace('\\', '/')
                if (name.isBlank()) continue
                val outFile = File(root, name).canonicalFile
                if (!outFile.path.startsWith(root.path + File.separator) && outFile != root) {
                    throw IllegalStateException("Unsafe zip entry: ${entry.name}")
                }
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    outFile.outputStream().use { zis.copyTo(it) }
                }
                zis.closeEntry()
            }
        }
    }

    fun importZip(store: LocalStore, assetsDir: File, zipFile: File): ImportZipResult {
        val tmp = Files.createTempDirectory("onc-import").toFile()
        try {
            unzipTo(zipFile, tmp)
            if (!File(tmp, ExportFormat.MANIFEST_FILE).exists()) {
                throw IllegalStateException("Not an Open Note library archive: manifest.json missing")
            }
            val library = ExportFormat.import(tmp.absolutePath)
            assetsDir.mkdirs()
            var assetCount = 0
            for ((name, bytes) in library.assets) {
                val target = File(assetsDir, name)
                target.writeBytes(bytes)
                assetCount++
                val mime = guessMime(name, bytes)
                val dims = if (mime.startsWith("image/")) imageDimensions(bytes) else (0 to 0)
                val ref = AssetRef(
                    sha256 = name,
                    mime = mime,
                    size = bytes.size.toLong(),
                    pixelWidth = dims.first,
                    pixelHeight = dims.second,
                    dpi = if (mime.startsWith("image/")) 96 else 0,
                )
                store.upsertAsset(ref, target.absolutePath)
            }
            store.saveState(library.state)
            val notebooks = library.notebooks
            val sections = notebooks.flatMap { it.sections }
            val pages = sections.flatMap { it.pages }
            val objects = pages.sumOf { it.objects.size }
            return ImportZipResult(
                notebookCount = notebooks.size,
                sectionCount = sections.size,
                pageCount = pages.size,
                objectCount = objects,
                assetCount = assetCount,
                library = library,
            )
        } finally {
            tmp.deleteRecursively()
        }
    }
}

object PdfExport {
    fun exportNotebookPdf(notebook: CanvasNotebook, assets: AssetManager, store: LocalStore, dest: File) {
        val pages = notebook.sections.filter { !it.deleted }.flatMap { it.pages.filter { !it.deleted } }
        PdfUtil.exportNotebookPdf(
            notebookTitle = notebook.title,
            pages = pages,
            assetBytes = { sha -> assets.readLocal(sha) },
            assetPixelSize = { sha ->
                val a = store.getAsset(sha)
                if (a != null && a.pixelWidth > 0) a.pixelWidth to a.pixelHeight
                else assets.readLocal(sha)?.let { imageDimensions(it) } ?: (0 to 0)
            },
            dest = dest,
        )
    }
}
