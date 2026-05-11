package dev.chuds.stilldialer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreeningRulesCodecTest {
    @Test
    fun parses_known_good_json_rules_file() {
        val rules = ScreeningRulesCodec.parseJson(
            """
            {
              "rules": [
                {"pattern": "^800", "action": "silence"},
                {"pattern": "^\\+1900", "action": "reject"}
              ]
            }
            """.trimIndent(),
        )

        assertEquals(
            listOf(
                ScreeningRule("^800", ScreeningAction.Silence),
                ScreeningRule("^\\+1900", ScreeningAction.Reject),
            ),
            rules,
        )
    }

    @Test
    fun rejects_bad_json_rules_file_with_useful_error() {
        val error = runCatching {
            ScreeningRulesCodec.parseJson(
                """{"rules":[{"pattern":"[", "action":"reject"}]}""",
            )
        }.exceptionOrNull()

        assertTrue(error is IllegalArgumentException)
        assertTrue(error!!.message!!.contains("invalid regex"))
    }

    @Test
    fun parses_plaintext_import_rules_and_rejects_unknown_actions() {
        val rules = ScreeningRulesCodec.parsePlainText(
            """
            # comment
            ^800 silence
            ^\+1900 reject
            """.trimIndent(),
        )

        assertEquals(2, rules.size)
        assertEquals(ScreeningAction.Silence, rules[0].action)
        assertEquals(ScreeningAction.Reject, rules[1].action)

        val error = runCatching {
            ScreeningRulesCodec.parsePlainText("^900 drop")
        }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
        assertTrue(error!!.message!!.contains("unknown action"))
    }

    @Test
    fun import_error_message_surfaces_parser_detail() {
        val error = runCatching {
            ScreeningRulesCodec.parsePlainText("[ reject")
        }.exceptionOrNull()!!

        val message = ScreeningRulesCodec.importErrorMessage(error)

        assertTrue(message.startsWith("import failed: rule 1 has invalid regex"))
        assertTrue(message.length <= 111)
    }

    @Test
    fun import_error_message_strips_json_wrapper() {
        val error = runCatching {
            ScreeningRulesCodec.parseJson(
                """{"rules":[{"pattern":"[", "action":"reject"}]}""",
            )
        }.exceptionOrNull()!!

        val message = ScreeningRulesCodec.importErrorMessage(error)

        assertTrue(message.startsWith("import failed: rule 1 has invalid regex"))
    }
}
