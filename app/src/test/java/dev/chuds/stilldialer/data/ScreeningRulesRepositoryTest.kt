package dev.chuds.stilldialer.data

import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class ScreeningRulesRepositoryTest {
    @Test
    fun addPreservesExistingDiskRulesOnColdRepository() = runBlocking {
        val filesRoot = Files.createTempDirectory("screening-rules-test").toFile()
        try {
            filesRoot.resolve("screening-rules.json").writeText(
                ScreeningRulesCodec.toJson(
                    listOf(ScreeningRule("^\\+1800", ScreeningAction.Silence)),
                ),
            )

            val repository = ScreeningRulesRepository(filesRoot)
            repository.add(ScreeningRule("^\\+1900", ScreeningAction.Reject))

            assertEquals(
                listOf(
                    ScreeningRule("^\\+1800", ScreeningAction.Silence),
                    ScreeningRule("^\\+1900", ScreeningAction.Reject),
                ),
                ScreeningRulesRepository(filesRoot).freshFromDisk(),
            )
        } finally {
            filesRoot.deleteRecursively()
        }
    }

    @Test
    fun appendAllMergesWithDiskRules() = runBlocking {
        val filesRoot = Files.createTempDirectory("screening-rules-test").toFile()
        try {
            filesRoot.resolve("screening-rules.json").writeText(
                ScreeningRulesCodec.toJson(
                    listOf(ScreeningRule("^\\+1800", ScreeningAction.Silence)),
                ),
            )

            ScreeningRulesRepository(filesRoot).appendAll(
                listOf(
                    ScreeningRule("^\\+1800", ScreeningAction.Silence),
                    ScreeningRule("^\\+1900", ScreeningAction.Reject),
                ),
            )

            assertEquals(
                listOf(
                    ScreeningRule("^\\+1800", ScreeningAction.Silence),
                    ScreeningRule("^\\+1900", ScreeningAction.Reject),
                ),
                ScreeningRulesRepository(filesRoot).freshFromDisk(),
            )
        } finally {
            filesRoot.deleteRecursively()
        }
    }
}
