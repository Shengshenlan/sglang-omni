package dev.voxt.android.models

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.net.HttpURLConnection
import java.net.URL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ModelManagerTest {
    @get:Rule val temporary = TemporaryFolder()

    private fun spec(id: String, content: String = "abc", bundled: Boolean = false): ModelSpec = ModelSpec(
        id = id, displayName = id, languages = listOf("zh"), kind = ModelKind.ASR,
        quantization = "INT8", files = listOf(ModelFile("model.onnx", content.length.toLong(), ModelChecksumVerifier.sha256(ByteArrayInputStream(content.toByteArray())), "https://models.example/model.onnx")),
        bundled = bundled, recommendation = "test", licenseUrl = "https://models.example/license",
    )

    @Test fun badChecksumDeletesTemporaryFileAndKeepsPreviousActiveModel() {
        val root = temporary.newFolder()
        val old = spec("old", bundled = true)
        val next = spec("next")
        val manager = ModelManager(root, listOf(old, next)) { Response(200, "bad") }
        manager.importBundled(old.id) { ByteArrayInputStream("abc".toByteArray()) }
        manager.activate(old.id)
        assertThrows(ModelChecksumException::class.java) { manager.downloadFromUserAction(next.id) }
        assertEquals(old.id, manager.activeModelId(ModelKind.ASR))
        assertNull(manager.modelDirectory(next.id))
        assertEquals(0L, manager.diskUsage().partialBytes)
        assertFalse(manager.states().first { it.spec.id == next.id }.installed)
        assertFalse(File(root, "partial/next/model.onnx.part").exists())
    }

    @Test fun resumesAfterNetworkFailureAndActivatesOnlyAfterVerification() {
        val model = spec("resume", "abcdef")
        val root = temporary.newFolder()
        val requests = mutableListOf<Response>()
        val manager = ModelManager(root, listOf(model)) {
            val response = if (requests.isEmpty()) Response(200, "", body = FailingInput())
                else Response(206, "cdef", mapOf("Content-Range" to "bytes 2-5/6"))
            requests.add(response)
            response
        }
        assertThrows(IOException::class.java) { manager.downloadFromUserAction(model.id) }
        assertEquals(2L, manager.diskUsage().partialBytes)
        assertNull(manager.activeModelId(ModelKind.ASR))
        val progress = mutableListOf<ModelDownloadProgress>()
        val directory = manager.downloadFromUserAction(model.id, onProgress = { progress.add(it) })
        assertEquals("bytes=2-", requests[1].getRequestProperty("Range"))
        assertEquals("abcdef", File(directory, "model.onnx").readText())
        assertEquals(6L, progress.last().downloadedBytes)
        manager.activate(model.id)
        assertEquals(model.id, ModelManager(root, listOf(model)).activeModelId(ModelKind.ASR))
        assertEquals(6L, manager.diskUsage().installedBytes)
        assertEquals(0L, manager.diskUsage().partialBytes)
    }

    @Test fun restartsSafelyWhenServerIgnoresRange() {
        val root = temporary.newFolder()
        val model = spec("restart", "abcdef")
        File(root, "partial/restart").mkdirs()
        File(root, "partial/restart/model.onnx.part").writeText("ab")
        val manager = ModelManager(root, listOf(model)) { Response(200, "abcdef") }
        assertEquals("abcdef", File(manager.downloadFromUserAction(model.id), "model.onnx").readText())
    }

    @Test fun invalidRangeDoesNotAppendOrActivate() {
        val root = temporary.newFolder()
        val model = spec("invalid", "abcdef")
        File(root, "partial/invalid").mkdirs()
        val partial = File(root, "partial/invalid/model.onnx.part").apply { writeText("ab") }
        val manager = ModelManager(root, listOf(model)) { Response(206, "cdef", mapOf("Content-Range" to "bytes 1-4/6")) }
        assertThrows(IOException::class.java) { manager.downloadFromUserAction(model.id) }
        assertEquals("ab", partial.readText())
        assertNull(manager.modelDirectory(model.id))
    }

    @Test fun cancelledDownloadAndInspectionNeverOpenNetwork() {
        val model = spec("cancel")
        val manager = ModelManager(temporary.newFolder(), listOf(model)) { error("unexpected network") }
        assertFalse(manager.states().single().installed)
        assertEquals(0L, manager.diskUsage().installedBytes)
        val cancellation = ModelDownloadCancellation().apply { cancel() }
        assertThrows(InterruptedIOException::class.java) { manager.downloadFromUserAction(model.id, cancellation) }
        assertNull(manager.activeModelId(ModelKind.ASR))
    }

    @Test fun activeDeletionIsBlockedAndInactiveDeletionReclaimsDisk() {
        val model = spec("delete", bundled = true)
        val manager = ModelManager(temporary.newFolder(), listOf(model))
        manager.importBundled(model.id) { ByteArrayInputStream("abc".toByteArray()) }
        manager.activate(model.id)
        assertThrows(IllegalStateException::class.java) { manager.delete(model.id) }
        assertNotNull(manager.modelDirectory(model.id))
        manager.deactivate(ModelKind.ASR)
        manager.delete(model.id)
        assertEquals(ModelDiskUsage(0, 0), manager.diskUsage())
        assertFalse(manager.states().single().installed)
    }

    @Test fun corruptedInstalledModelCannotBeActivated() {
        val model = spec("corrupt", bundled = true)
        val manager = ModelManager(temporary.newFolder(), listOf(model))
        val directory = manager.importBundled(model.id) { ByteArrayInputStream("abc".toByteArray()) }
        File(directory, "model.onnx").writeText("bad")
        assertThrows(ModelChecksumException::class.java) { manager.activate(model.id) }
        assertNull(manager.activeModelId(ModelKind.ASR))
    }

    @Test fun redirectCannotDowngradeToHttp() {
        val model = spec("redirect")
        var requests = 0
        val manager = ModelManager(temporary.newFolder(), listOf(model)) {
            requests++
            Response(302, "", mapOf("Location" to "http://models.example/model.onnx"))
        }
        assertThrows(IllegalStateException::class.java) { manager.downloadFromUserAction(model.id) }
        assertEquals(1, requests)
        assertNull(manager.modelDirectory(model.id))
    }

    @Test fun multiFileModelIsInvisibleUntilEveryArtifactPassesVerification() {
        val first = spec("multiple")
        val second = ModelFile("tokens.txt", 3, first.sha256, "https://models.example/tokens.txt")
        val model = first.copy(files = first.files + second)
        val root = temporary.newFolder()
        var corruptTokens = true
        val manager = ModelManager(root, listOf(model)) { uri ->
            Response(200, if (uri.path.endsWith("tokens.txt") && corruptTokens) "bad" else "abc")
        }
        assertThrows(ModelChecksumException::class.java) { manager.downloadFromUserAction(model.id) }
        assertNull(manager.modelDirectory(model.id))
        assertEquals(3L, manager.diskUsage().partialBytes)
        corruptTokens = false
        val installed = manager.downloadFromUserAction(model.id)
        assertEquals("abc", File(installed, "tokens.txt").readText())
        assertEquals(6L, manager.diskUsage().installedBytes)
    }

    @Test fun recoversVerifiedStagingFilesAfterInterruptedAtomicPublication() {
        val root = temporary.newFolder()
        val model = spec("publish")
        File(root, "partial/publish").mkdirs()
        File(root, "partial/publish/model.onnx").writeText("abc")
        val manager = ModelManager(root, listOf(model)) { error("verified file must not download again") }
        assertEquals("abc", File(manager.downloadFromUserAction(model.id), "model.onnx").readText())
        assertEquals(0L, manager.diskUsage().partialBytes)
    }

    private class Response(
        private val status: Int,
        content: String,
        private val headers: Map<String, String> = emptyMap(),
        private val body: InputStream = ByteArrayInputStream(content.toByteArray()),
    ) : HttpURLConnection(URL("https://models.example/model.onnx")) {
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy(): Boolean = false
        override fun getResponseCode(): Int = status
        override fun getHeaderField(name: String?): String? = name?.let { headers[it] }
        override fun getInputStream(): InputStream = body
    }

    private class FailingInput : InputStream() {
        private var delivered = false
        override fun read(): Int = throw IOException("network unavailable")
        override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
            if (delivered) throw IOException("network unavailable")
            bytes[offset] = 'a'.code.toByte()
            bytes[offset + 1] = 'b'.code.toByte()
            delivered = true
            return 2
        }
    }
}
