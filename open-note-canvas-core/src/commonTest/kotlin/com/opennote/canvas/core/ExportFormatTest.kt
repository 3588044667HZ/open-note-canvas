package com.opennote.canvas.core

import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ExportFormatTest {

    @Test
    fun sha256KnownVectors() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            sha256Hex("abc".encodeToByteArray()),
        )
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            sha256Hex(ByteArray(0)),
        )
        assertEquals(
            "248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1",
            sha256Hex("abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq".encodeToByteArray()),
        )
        val bytes = "hello".encodeToByteArray()
        assertEquals(sha256Hex(bytes), ExportFormat.sha256(bytes))
    }

    @Test
    fun exportImportRoundtrip() {
        val assetBytes = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9)
        val inkBytes = "ink-block-bytes".encodeToByteArray()
        val thumbBytes = byteArrayOf(10, 20, 30)
        val assetSha = sha256Hex(assetBytes)
        val inkSha = sha256Hex(inkBytes)

        val objects = listOf(
            CanvasObject(
                id = "o1",
                kind = ObjectKind.STROKE,
                z = "1",
                payloadJson = """{"pointsRef":"sha256:$inkSha"}""",
                revision = Revision(4, "android-1"),
            ),
            CanvasObject(
                id = "o2",
                kind = ObjectKind.IMAGE,
                z = "2.5",
                rect = RectI(0, 0, 600000, 400000),
                asset = AssetRef(assetSha, "image/png", assetBytes.size.toLong(), 2400, 1600, 300),
                revision = Revision(5, "android-1"),
            ),
        )
        val page = CanvasPage(
            id = "page-1",
            sectionId = "sec-1",
            title = "Page 1",
            orderKey = "a0",
            backgroundAssetId = assetSha,
            width = 210000,
            height = 297000,
            objects = objects,
            revision = Revision(3, "android-1"),
        )
        val section = CanvasSection(
            id = "sec-1",
            canvasId = "nb-1",
            title = "Section 1",
            orderKey = "a0",
            pages = listOf(page),
            revision = Revision(2, "android-1"),
        )
        val notebook = CanvasNotebook(
            id = "nb-1",
            title = "Notebook 1",
            sections = listOf(section),
            revision = Revision(1, "android-1"),
            orderKey = "a0",
        )
        val state = MaterializedState(notebooks = listOf(notebook))

        val dir = "build/tmp/export-roundtrip-${newId()}"
        try {
            val manifest = ExportFormat.export(
                state = state,
                targetDir = dir,
                libraryId = "lib-1",
                assets = mapOf(assetSha to assetBytes),
                ink = mapOf("page-1/$inkSha" to inkBytes),
                thumbs = mapOf("page-1" to thumbBytes),
                rendererVersion = "2",
            )
            assertEquals(1, manifest.schemaVersion)
            assertEquals("lib-1", manifest.libraryId)
            assertEquals("nb-1", manifest.notebooks.single().id)
            assertEquals("page-1", manifest.notebooks.single().sections.single().pages.single().id)

            assertTrue(PlatformFs.exists(joinPath(dir, "manifest.json")))
            assertTrue(PlatformFs.exists(joinPath(dir, "notebooks", "nb-1", "notebook.json")))
            assertTrue(PlatformFs.exists(joinPath(dir, "pages", "page-1", "page.json")))
            assertTrue(PlatformFs.exists(joinPath(dir, "assets", assetSha)))
            assertTrue(PlatformFs.exists(joinPath(dir, "pages", "page-1", "ink", "$inkSha.pb.zst")))
            assertTrue(PlatformFs.exists(joinPath(dir, "thumbs", "page-1.webp")))

            val pageJson = CanvasJson.parseToJsonElement(
                PlatformFs.readBytes(joinPath(dir, "pages", "page-1", "page.json")).decodeToString()
            ).jsonObject
            assertEquals(1, pageJson["schemaVersion"]!!.jsonPrimitive.content.toInt())
            assertEquals("page-1", pageJson["id"]!!.jsonPrimitive.content)
            assertEquals("2", pageJson["rendererVersion"]!!.jsonPrimitive.content)

            val imported = ExportFormat.import(dir)
            assertEquals(manifest, imported.manifest)
            assertEquals(state.notebooks, imported.notebooks)
            assertEquals(state.notebooks, imported.state.notebooks)
            assertContentEquals(assetBytes, imported.assets[assetSha])
            assertContentEquals(inkBytes, imported.ink["page-1/$inkSha"])
            assertContentEquals(thumbBytes, imported.thumbs["page-1"])
        } finally {
            PlatformFs.deleteRecursively(dir)
        }
    }

    @Test
    fun exportAcceptsRawBytesAssetKeys() {
        val bytes = "raw-asset".encodeToByteArray()
        val dir = "build/tmp/export-raw-${newId()}"
        try {
            ExportFormat.export(
                notebooks = emptyList(),
                targetDir = dir,
                assets = mapOf("not-a-sha" to bytes),
            )
            val sha = sha256Hex(bytes)
            assertTrue(PlatformFs.exists(joinPath(dir, "assets", sha)))
            assertNotNull(ExportFormat.import(dir).assets[sha])
        } finally {
            PlatformFs.deleteRecursively(dir)
        }
    }
}
