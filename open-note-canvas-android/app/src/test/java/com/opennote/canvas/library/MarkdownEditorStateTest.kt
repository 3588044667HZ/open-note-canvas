package com.opennote.canvas.library

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.opennote.canvas.core.ApiException
import com.opennote.canvas.core.LibraryFile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.nio.charset.Charset

class MarkdownEditorStateTest {

    private class FakeBackend(
        var content: ByteArray = "hello".toByteArray(Charsets.UTF_8),
        override val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
    ) : MarkdownEditorBackend {
        var truncated = false
        var readError: Exception? = null
        var replaceError: Exception? = null
        var latestError: Exception? = null
        var serverResponse: LibraryFile? = null
        var latest: LibraryFile? = null
        var replaceGate: CompletableDeferred<Unit>? = null
        var readCalls = 0
        var replaceCalls = 0
        var latestCalls = 0
        var lastReplaceFile: LibraryFile? = null
        var lastReplaceBytes: ByteArray? = null
        var lastLatestFolderId: String? = "__unset__"
        val saved = ArrayList<LibraryFile>()
        val reloaded = ArrayList<LibraryFile>()

        override suspend fun readBytes(fileId: String, maxBytes: Int): PreviewBytes {
            readCalls++
            readError?.let { throw it }
            return PreviewBytes(content, truncated)
        }

        override suspend fun replaceFile(file: LibraryFile, bytes: ByteArray): LibraryFile {
            replaceCalls++
            lastReplaceFile = file
            lastReplaceBytes = bytes
            replaceGate?.await()
            replaceError?.let { throw it }
            content = bytes
            return serverResponse ?: LibraryFile(
                id = file.id,
                folderId = file.folderId,
                name = file.name,
                ext = file.ext,
                sha256 = "sha-saved",
                size = bytes.size.toLong(),
                rev = file.rev + 1,
                updatedAt = "2026-12-21T12:00:00Z",
                previewKind = "markdown",
            )
        }

        override suspend fun latestFile(folderId: String?, fileId: String): LibraryFile? {
            latestCalls++
            lastLatestFolderId = folderId
            latestError?.let { throw it }
            return latest
        }

        override fun onSaved(updated: LibraryFile) {
            saved += updated
        }

        override fun onReloaded(updated: LibraryFile) {
            reloaded += updated
        }
    }

    private fun file(
        name: String = "notes.md",
        size: Long = 5L,
        rev: Int = 2,
        sha: String = "sha-old",
        folderId: String? = "d1",
    ) = LibraryFile(
        id = "f1",
        folderId = folderId,
        folderPath = "/docs",
        name = name,
        ext = "md",
        mime = "text/markdown",
        size = size,
        sha256 = sha,
        rev = rev,
        previewKind = "markdown",
        updatedAt = "2026-12-20T00:00:00Z",
    )

    private fun ready(
        backend: FakeBackend,
        libraryFile: LibraryFile = file(),
    ): MarkdownEditorState {
        val state = MarkdownEditorState(libraryFile, backend)
        state.load()
        return state
    }

    @Test
    fun loadDecodesContentAndResetsBaselineAndCursor() {
        val backend = FakeBackend(
            content = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
                "# Title\n".toByteArray(Charsets.UTF_8),
        )
        val state = ready(backend)
        assertEquals(MarkdownEditorPhase.READY, state.ui.phase)
        assertFalse(state.ui.tooLarge)
        assertEquals("# Title\n", state.text)
        assertEquals("# Title\n", state.baseline)
        assertFalse(state.dirty)
        assertEquals(TextRange(0), state.value.selection)
        assertEquals(1, backend.readCalls)
        assertEquals(MarkdownEditorMode.EDIT, state.mode)
        assertFalse(state.fullscreen)
        state.dispose()
    }

    @Test
    fun loadDecodesGb18030Content() {
        val gb = "中文".toByteArray(Charset.forName("GB18030"))
        val backend = FakeBackend(content = gb)
        val state = ready(backend, file(size = gb.size.toLong()))
        assertEquals("中文", state.text)
        assertFalse(state.dirty)
        state.dispose()
    }

    @Test
    fun loadSkipsDownloadWhenMetadataExceedsLimit() {
        val backend = FakeBackend()
        val state = MarkdownEditorState(file(size = MAX_MD_EDIT_BYTES.toLong() + 1L), backend)
        state.load()
        assertEquals(MarkdownEditorPhase.TOO_LARGE, state.ui.phase)
        assertTrue(state.ui.tooLarge)
        assertEquals(0, backend.readCalls)
        assertTrue(state.text.isEmpty())
        state.dispose()
    }

    @Test
    fun loadDegradesToTooLargeWhenStreamIsTruncated() {
        val backend = FakeBackend()
        backend.truncated = true
        val state = ready(backend, file(size = 0L))
        assertEquals(MarkdownEditorPhase.TOO_LARGE, state.ui.phase)
        assertTrue(state.ui.tooLarge)
        assertEquals(1, backend.readCalls)
        assertTrue(state.text.isEmpty())
        state.dispose()
    }

    @Test
    fun loadErrorCanBeRetried() {
        val backend = FakeBackend()
        backend.readError = IOException("network down")
        val state = MarkdownEditorState(file(), backend)
        state.load()
        assertEquals(MarkdownEditorPhase.ERROR, state.ui.phase)
        assertNotNull(state.ui.loadError)
        assertTrue(state.ui.loadError!!.contains("network down"))

        backend.readError = null
        backend.content = "recovered".toByteArray(Charsets.UTF_8)
        state.load()
        assertEquals(MarkdownEditorPhase.READY, state.ui.phase)
        assertEquals("recovered", state.text)
        assertNull(state.ui.loadError)
        state.dispose()
    }

    @Test
    fun loadUnauthorizedSetsErrorWithoutCrashing() {
        val backend = FakeBackend()
        backend.readError = CloudUnauthorizedException()
        val state = MarkdownEditorState(file(), backend)
        state.load()
        assertEquals(MarkdownEditorPhase.ERROR, state.ui.phase)
        assertEquals("Session expired", state.ui.loadError)
        state.dispose()
    }

    @Test
    fun draftModeFullscreenAndCursorSurviveSwitches() {
        val backend = FakeBackend(content = "hello".toByteArray(Charsets.UTF_8))
        val state = ready(backend)
        state.onTextChange(TextFieldValue("hello!", TextRange(2, 4)))
        assertTrue(state.dirty)

        state.setMode(MarkdownEditorMode.PREVIEW)
        state.setFullscreen(true)
        assertEquals("hello!", state.text)
        assertEquals(TextRange(2, 4), state.value.selection)
        assertEquals(MarkdownEditorMode.PREVIEW, state.mode)
        assertTrue(state.fullscreen)
        assertTrue(state.dirty)

        state.setFullscreen(false)
        state.setMode(MarkdownEditorMode.EDIT)
        assertEquals("hello!", state.text)
        assertEquals(TextRange(2, 4), state.value.selection)
        assertFalse(state.fullscreen)
        assertEquals(MarkdownEditorMode.EDIT, state.mode)
        assertEquals(1, backend.readCalls)
        state.dispose()
    }

    @Test
    fun toolbarApplyUpdatesDraftSelectionAndDirty() {
        val backend = FakeBackend(content = "hello".toByteArray(Charsets.UTF_8))
        val state = ready(backend)
        state.onTextChange(TextFieldValue("hello", TextRange(0, 5)))
        state.applyTool(MarkdownTool.BOLD)
        assertEquals("**hello**", state.text)
        assertEquals(TextRange(2, 7), state.value.selection)
        assertTrue(state.dirty)
        assertEquals(MarkdownEditorPhase.READY, state.ui.phase)
        state.dispose()
    }

    @Test
    fun editsIgnoredWhenNotReady() {
        val backend = FakeBackend()
        backend.readError = IOException("x")
        val state = MarkdownEditorState(file(), backend)
        state.load()
        state.onTextChange(TextFieldValue("abc"))
        state.applyTool(MarkdownTool.BOLD)
        assertTrue(state.text.isEmpty())
        state.dispose()
    }

    @Test
    fun saveSuccessUpdatesFileBaselineDirtyAndNotifies() {
        val backend = FakeBackend(content = "old".toByteArray(Charsets.UTF_8))
        val state = ready(backend)
        state.onTextChange(TextFieldValue("new content", TextRange(0, 4)))
        var closed = false
        state.save(onSuccess = { closed = true })

        assertEquals(1, backend.replaceCalls)
        assertEquals(2, backend.lastReplaceFile!!.rev)
        assertEquals("f1", backend.lastReplaceFile!!.id)
        assertEquals("new content", String(backend.lastReplaceBytes!!, Charsets.UTF_8))
        assertFalse(state.saving)
        assertFalse(state.dirty)
        assertFalse(state.conflict)
        assertNull(state.error)
        assertEquals("已保存", state.ui.message)
        assertEquals("new content", state.baseline)
        assertEquals(3, state.file.rev)
        assertEquals("sha-saved", state.file.sha256)
        assertEquals("new content".length.toLong(), state.file.size)
        assertEquals("2026-12-21T12:00:00Z", state.file.updatedAt)
        assertEquals("notes.md", state.file.name)
        assertEquals("d1", state.file.folderId)
        assertEquals(1, backend.saved.size)
        assertEquals(3, backend.saved[0].rev)
        assertEquals("new content", state.text)
        assertEquals(TextRange(0, 4), state.value.selection)
        assertTrue(closed)
        state.dispose()
    }

    @Test
    fun duplicateSaveIsIgnoredAndEditsDuringSaveStayDirty() = runBlocking {
        val backend = FakeBackend(content = "old".toByteArray(Charsets.UTF_8))
        val gate = CompletableDeferred<Unit>()
        backend.replaceGate = gate
        val state = ready(backend)
        state.onTextChange(TextFieldValue("v1", TextRange(1)))
        state.save()
        assertTrue(state.saving)
        assertEquals(1, backend.replaceCalls)

        state.save()
        assertEquals(1, backend.replaceCalls)

        state.onTextChange(TextFieldValue("v2", TextRange(2)))
        backend.replaceGate = null
        gate.complete(Unit)

        assertFalse(state.saving)
        assertEquals("v1", state.baseline)
        assertEquals("v2", state.text)
        assertTrue(state.dirty)
        assertEquals(3, state.file.rev)
        assertEquals(1, backend.saved.size)
        assertEquals(TextRange(2), state.value.selection)
        state.dispose()
    }

    @Test
    fun emptyContentIsRejectedWithoutNetworkCall() {
        val backend = FakeBackend(content = ByteArray(0))
        val state = ready(backend, file(size = 0L))
        assertFalse(state.dirty)
        state.save()
        assertEquals(0, backend.replaceCalls)
        assertEquals(MarkdownEdit.EMPTY_CONTENT_MESSAGE, state.ui.error)
        assertFalse(state.saving)
        assertFalse(state.conflict)
        state.dispose()
    }

    @Test
    fun deletingAllTextThenSavingIsRejected() {
        val backend = FakeBackend(content = "x".toByteArray(Charsets.UTF_8))
        val state = ready(backend)
        state.onTextChange(TextFieldValue(""))
        assertTrue(state.dirty)
        state.save()
        assertEquals(0, backend.replaceCalls)
        assertEquals(MarkdownEdit.EMPTY_CONTENT_MESSAGE, state.ui.error)
        assertTrue(state.dirty)
        state.dispose()
    }

    @Test
    fun oversizedDraftIsRejectedBeforeUpload() {
        val backend = FakeBackend(content = "x".toByteArray(Charsets.UTF_8))
        val state = ready(backend)
        state.onTextChange(TextFieldValue("a".repeat(MAX_MD_EDIT_BYTES + 1)))
        state.save()
        assertEquals(0, backend.replaceCalls)
        assertEquals(MarkdownEdit.TOO_LARGE_MESSAGE, state.ui.error)
        state.dispose()
    }

    @Test
    fun saveConflict409KeepsDraftAndCanRetry() {
        val backend = FakeBackend(content = "old".toByteArray(Charsets.UTF_8))
        val state = ready(backend)
        state.onTextChange(TextFieldValue("my draft", TextRange(3)))
        backend.replaceError = ApiException(409, "Conflict: file rev mismatch", 409)
        state.save()

        assertTrue(state.conflict)
        assertFalse(state.saving)
        assertNull(state.ui.error)
        assertEquals(MarkdownEdit.CONFLICT_MESSAGE, state.ui.message)
        assertEquals("my draft", state.text)
        assertEquals("old", state.baseline)
        assertTrue(state.dirty)
        assertEquals(2, state.file.rev)
        assertEquals("sha-old", state.file.sha256)
        assertTrue(backend.saved.isEmpty())
        assertEquals(TextRange(3), state.value.selection)
        assertEquals(1, backend.replaceCalls)

        // Retry succeeds once the backend no longer conflicts; rev used is still the local one.
        backend.replaceError = null
        state.save()
        assertEquals(2, backend.replaceCalls)
        assertEquals(2, backend.lastReplaceFile!!.rev)
        assertFalse(state.conflict)
        assertFalse(state.dirty)
        assertEquals(3, state.file.rev)
        assertEquals(1, backend.saved.size)
        state.dispose()
    }

    @Test
    fun conflictAlsoDetectedFromHttpStatus409() {
        val backend = FakeBackend(content = "old".toByteArray(Charsets.UTF_8))
        val state = ready(backend)
        state.onTextChange(TextFieldValue("mine"))
        backend.replaceError = ApiException(10400, "Conflict: file rev mismatch", 409)
        state.save()
        assertTrue(state.conflict)
        assertEquals("mine", state.text)
        assertTrue(state.dirty)
        state.dispose()
    }

    @Test
    fun networkFailureKeepsDraftAndAllowsRetry() {
        val backend = FakeBackend(content = "old".toByteArray(Charsets.UTF_8))
        val state = ready(backend)
        state.onTextChange(TextFieldValue("mine"))
        backend.replaceError = IOException("connection reset")
        state.save()

        assertFalse(state.saving)
        assertFalse(state.conflict)
        assertNotNull(state.ui.error)
        assertTrue(state.ui.error!!.startsWith("保存失败："))
        assertTrue(state.ui.error!!.contains("connection reset"))
        assertEquals("mine", state.text)
        assertTrue(state.dirty)
        assertEquals(2, state.file.rev)
        assertTrue(backend.saved.isEmpty())

        backend.replaceError = null
        state.save()
        assertNull(state.ui.error)
        assertFalse(state.dirty)
        assertEquals(3, state.file.rev)
        assertEquals(2, backend.replaceCalls)
        state.dispose()
    }

    @Test
    fun unauthorizedSaveKeepsDraftSilently() {
        val backend = FakeBackend(content = "old".toByteArray(Charsets.UTF_8))
        val state = ready(backend)
        state.onTextChange(TextFieldValue("mine"))
        backend.replaceError = CloudUnauthorizedException()
        state.save()
        assertFalse(state.saving)
        assertFalse(state.conflict)
        assertNull(state.ui.error)
        assertEquals("mine", state.text)
        assertTrue(state.dirty)
        assertTrue(backend.saved.isEmpty())
        state.dispose()
    }

    @Test
    fun reloadLatestReplacesDraftAndMetadataAfterConflict() {
        val backend = FakeBackend(content = "old".toByteArray(Charsets.UTF_8))
        val state = ready(backend)
        state.onTextChange(TextFieldValue("mine", TextRange(2)))
        backend.replaceError = ApiException(409, "Conflict: file rev mismatch", 409)
        state.save()
        assertTrue(state.conflict)

        backend.latest = file(rev = 5, sha = "sha-server", size = 6L)
        backend.content = "server".toByteArray(Charsets.UTF_8)
        state.reloadLatest()

        assertEquals("d1", backend.lastLatestFolderId)
        assertFalse(state.conflict)
        assertFalse(state.dirty)
        assertFalse(state.reloading)
        assertNull(state.ui.error)
        assertEquals("已加载最新内容", state.ui.message)
        assertEquals("server", state.text)
        assertEquals("server", state.baseline)
        assertEquals(TextRange(0), state.value.selection)
        assertEquals(5, state.file.rev)
        assertEquals("sha-server", state.file.sha256)
        assertEquals(6L, state.file.size)
        assertEquals("d1", state.file.folderId)
        assertEquals("/docs", state.file.folderPath)
        assertEquals(2, backend.readCalls)
        assertEquals(1, backend.reloaded.size)
        assertEquals(5, backend.reloaded[0].rev)
        state.dispose()
    }

    @Test
    fun saveAfterReloadUsesLatestServerRev() {
        val backend = FakeBackend(content = "old".toByteArray(Charsets.UTF_8))
        val state = ready(backend)
        state.onTextChange(TextFieldValue("mine"))
        backend.replaceError = ApiException(409, "Conflict: file rev mismatch", 409)
        state.save()

        backend.latest = file(rev = 5, sha = "sha-server", size = 6L)
        backend.content = "server".toByteArray(Charsets.UTF_8)
        backend.replaceError = null
        state.reloadLatest()
        state.onTextChange(TextFieldValue("server v2"))
        state.save()

        assertEquals(5, backend.lastReplaceFile!!.rev)
        assertFalse(state.dirty)
        assertEquals(6, state.file.rev)
        assertEquals(1, backend.saved.size)
        assertEquals(6, backend.saved[0].rev)
        state.dispose()
    }

    @Test
    fun reloadLatestMissingFileKeepsDraftAndConflict() {
        val backend = FakeBackend(content = "old".toByteArray(Charsets.UTF_8))
        val state = ready(backend)
        state.onTextChange(TextFieldValue("mine"))
        backend.replaceError = ApiException(409, "Conflict: file rev mismatch", 409)
        state.save()

        backend.latest = null
        state.reloadLatest()
        assertFalse(state.reloading)
        assertNotNull(state.ui.error)
        assertTrue(state.ui.error!!.contains("不存在"))
        assertTrue(state.conflict)
        assertEquals("mine", state.text)
        assertTrue(state.dirty)
        assertEquals(2, state.file.rev)
        assertTrue(backend.reloaded.isEmpty())
        state.dispose()
    }

    @Test
    fun reloadLatestNetworkFailureKeepsDraft() {
        val backend = FakeBackend(content = "old".toByteArray(Charsets.UTF_8))
        val state = ready(backend)
        state.onTextChange(TextFieldValue("mine"))
        backend.replaceError = ApiException(409, "Conflict: file rev mismatch", 409)
        state.save()

        backend.latest = file(rev = 5, sha = "sha-server", size = 6L)
        backend.readError = IOException("offline")
        state.reloadLatest()
        assertFalse(state.reloading)
        assertNotNull(state.ui.error)
        assertTrue(state.ui.error!!.startsWith("重新加载失败："))
        assertTrue(state.conflict)
        assertEquals("mine", state.text)
        assertTrue(state.dirty)
        assertEquals(2, state.file.rev)
        state.dispose()
    }

    @Test
    fun reloadLatestTooLargeSwitchesToTooLargeState() {
        val backend = FakeBackend(content = "old".toByteArray(Charsets.UTF_8))
        val state = ready(backend)
        state.onTextChange(TextFieldValue("mine"))
        backend.replaceError = ApiException(409, "Conflict: file rev mismatch", 409)
        state.save()

        backend.latest = file(rev = 5, sha = "sha-server", size = MAX_MD_EDIT_BYTES.toLong() + 10L)
        state.reloadLatest()
        assertEquals(MarkdownEditorPhase.TOO_LARGE, state.ui.phase)
        assertTrue(state.ui.tooLarge)
        assertFalse(state.reloading)
        assertFalse(state.conflict)
        assertTrue(state.text.isEmpty())
        assertEquals(5, state.file.rev)
        state.dispose()
    }

    @Test
    fun savedResponseWithServerRenameUpdatesFileName() {
        val backend = FakeBackend(content = "old".toByteArray(Charsets.UTF_8))
        val state = ready(backend)
        backend.serverResponse = LibraryFile(
            id = "f1",
            name = "notes (1).md",
            ext = "md",
            sha256 = "sha-renamed",
            size = 3L,
            rev = 7,
            updatedAt = "t7",
            previewKind = "markdown",
        )
        state.onTextChange(TextFieldValue("new"))
        state.save()
        assertEquals("notes (1).md", state.file.name)
        assertEquals(7, state.file.rev)
        assertEquals("sha-renamed", state.file.sha256)
        assertEquals(3L, state.file.size)
        assertEquals("d1", state.file.folderId)
        state.dispose()
    }
}
