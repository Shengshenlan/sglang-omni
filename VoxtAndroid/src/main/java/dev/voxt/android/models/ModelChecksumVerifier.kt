package dev.voxt.android.models

import java.io.File
import java.io.InputStream
import java.security.MessageDigest

object ModelChecksumVerifier {
    fun sha256(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    fun sha256(file: File): String = file.inputStream().use { sha256(it) }

    fun verify(file: File, expectedSha256: String): Boolean {
        require(expectedSha256.matches(Regex("[a-fA-F0-9]{64}")))
        return file.isFile && MessageDigest.isEqual(
            sha256(file).toByteArray(Charsets.US_ASCII),
            expectedSha256.lowercase().toByteArray(Charsets.US_ASCII),
        )
    }
}
