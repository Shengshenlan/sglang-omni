package dev.voxt.android.models

import java.io.ByteArrayInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ModelChecksumVerifierTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun matchesKnownDigestAndRejectsCorruption() {
        val digest = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        val file = temporary.newFile().apply { writeText("abc") }
        assertEquals(digest, ModelChecksumVerifier.sha256(ByteArrayInputStream("abc".toByteArray())))
        assertTrue(ModelChecksumVerifier.verify(file, digest.uppercase()))
        file.writeText("abd")
        assertFalse(ModelChecksumVerifier.verify(file, digest))
    }

    @Test fun hashesAcrossBufferBoundariesWithoutLoadingTheWholeInput() {
        val bytes = ByteArray(200_000) { (it % 251).toByte() }
        val expected = java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        assertEquals(expected, ModelChecksumVerifier.sha256(ByteArrayInputStream(bytes)))
    }
}
