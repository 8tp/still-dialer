package dev.chuds.stilldialer.data

import java.nio.file.Files
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BlockListRepositoryTest {

    @Test
    fun addPreservesExistingDiskEntries() = runBlocking {
        val filesRoot = Files.createTempDirectory("dialer-block-list-test").toFile()
        try {
            filesRoot.resolve("blocked.json").writeText("""{"blocked":["+15551234567"]}""")

            val repository = BlockListRepository(filesRoot)
            repository.add("+15557654321")

            assertEquals(
                setOf("+15551234567", "+15557654321"),
                BlockListRepository(filesRoot).snapshot(),
            )
        } finally {
            filesRoot.deleteRecursively()
        }
    }

    @Test
    fun isBlocked_treatsE164AndBareDigitsAsTheSameNumber() = runBlocking {
        val filesRoot = Files.createTempDirectory("dialer-block-list-test").toFile()
        try {
            filesRoot.resolve("blocked.json").writeText("""{"blocked":["+15551234567"]}""")
            val repository = BlockListRepository(filesRoot)

            assertTrue(repository.isBlocked("+15551234567"))
            assertTrue(repository.isBlocked("15551234567"))
            assertTrue(repository.isBlocked("+1 (555) 123-4567"))
            assertTrue(repository.isBlocked("1 (555) 123-4567"))

            assertFalse(repository.isBlocked("+15551234568"))
            assertFalse(repository.isBlocked("5551234567"))
            assertFalse(repository.isBlocked("from:+15551234567"))
        } finally {
            filesRoot.deleteRecursively()
        }
    }

    @Test
    fun addPreservesConcurrentWritesAcrossRepositoryInstances() = runBlocking {
        val filesRoot = Files.createTempDirectory("dialer-block-list-test").toFile()
        try {
            val first = BlockListRepository(filesRoot)
            val second = BlockListRepository(filesRoot)

            coroutineScope {
                awaitAll(
                    async { first.add("+15550000001") },
                    async { second.add("+15550000002") },
                )
            }

            assertEquals(
                setOf("+15550000001", "+15550000002"),
                BlockListRepository(filesRoot).snapshot(),
            )
        } finally {
            filesRoot.deleteRecursively()
        }
    }
}
