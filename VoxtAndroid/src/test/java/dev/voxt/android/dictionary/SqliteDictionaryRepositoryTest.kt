package dev.voxt.android.dictionary

import android.content.Context
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28])
class SqliteDictionaryRepositoryTest {
    @Test fun sqliteCrudReopenAndAtomicImport() {
        val context: Context = RuntimeEnvironment.getApplication()
        val databaseName = "dictionary-${UUID.randomUUID()}.db"
        val first = DictionaryEntry("SGLang", listOf("s g lang"), listOf("思记浪"), "first")
        val second = DictionaryEntry("Voxt", listOf("vox"), id = "second")
        try {
            SqliteDictionaryRepository(context, databaseName).use { repository -> repository.upsertAll(listOf(first, second)) }
            SqliteDictionaryRepository(context, databaseName).use { repository ->
                assertEquals(first, repository.get("first"))
                assertEquals(listOf(first), repository.list("思记"))
                assertEquals("first", repository.upsert(DictionaryEntry("SGLang", listOf("new alias"))).id)
                assertEquals(2, repository.list().size)
                repository.upsert(first)
                try {
                    repository.upsertAll(listOf(first.copy(aliases = listOf("must roll back")), second.copy(term = "SGLang")))
                    throw AssertionError("Conflicting edit must fail")
                } catch (_: IllegalArgumentException) { }
                assertEquals(first, repository.get("first"))
                assertEquals(second, repository.get("second"))
                assertTrue(repository.delete("second"))
                assertNull(repository.get("second"))
            }
        } finally { context.deleteDatabase(databaseName) }
    }
}
