package dev.lai.runtime.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolCallParserTest {
    private val parser = ToolCallParser()

    @Test
    fun `natural assistant text is not treated as a tool call`() {
        assertTrue(parser.parse("আমি আপনাকে ধাপগুলো বুঝিয়ে দিচ্ছি।") is ToolCallParseResult.NotToolCall)
        assertTrue(parser.parse("{\"answer\":\"ordinary JSON\"}") is ToolCallParseResult.NotToolCall)
        assertTrue(parser.parse("{ordinary braces}") is ToolCallParseResult.NotToolCall)
    }

    @Test
    fun `strict nested type proposal preserves Bangla and requires trusted review`() {
        val result = parser.parse(
            """{"id":"call-1","name":"screen.type","arguments":{"selector":{"viewId":"com.example:id/input"},"text":"বাংলা লিখুন"}}""",
        ) as ToolCallParseResult.Accepted
        assertEquals("screen.type", result.call.name)
        assertEquals("বাংলা লিখুন", result.call.arguments["text"].toString().trim('"'))
        assertEquals(ToolRisk.SENSITIVE, result.definition.risk)
        assertTrue(result.definition.requiresConfirmation)
        assertTrue(result.confirmationSummary.contains("বাংলা লিখুন"))

        val escaped = parser.parse(
            """{"id":"call-2","name":"screen.type","arguments":{"selector":{"viewId":"field"},"text":"line 1\nline 2"}}""",
        ) as ToolCallParseResult.Accepted
        assertTrue(escaped.confirmationSummary.contains("\\n"))
        assertFalse(escaped.confirmationSummary.contains('\n'))
    }

    @Test
    fun `all built in envelope shapes have a validated path`() {
        val accepted = listOf(
            """{"id":"a1","name":"screen.snapshot","arguments":{}}""",
            """{"id":"a2","name":"screen.click","arguments":{"text":"Continue"}}""",
            """{"id":"a3","name":"screen.scroll","arguments":{"selector":{"path":[0,2,1]},"forward":false}}""",
            """{"id":"a4","name":"system.global_action","arguments":{"action":"back"}}""",
            """{"id":"a5","name":"app.launch","arguments":{"package":"com.example.app"}}""",
            """{"id":"a6","name":"ocr.current_screen","arguments":{}}""",
            """{"id":"a7","name":"shell.operation","arguments":{"operation":"settings.get","arguments":{"namespace":"system","key":"screen_brightness"}}}""",
        )
        accepted.forEach { source ->
            assertTrue(source, parser.parse(source) is ToolCallParseResult.Accepted)
        }
    }

    @Test
    fun `model cannot smuggle confirmation or sensitive input authority`() {
        val confirmed = parser.parse(
            """{"id":"x","name":"screen.click","arguments":{"text":"OK"},"confirmed":true}""",
        ) as ToolCallParseResult.Rejected
        assertTrue(confirmed.message.contains("Unknown field"))

        val sensitive = parser.parse(
            """{"id":"x","name":"screen.type","arguments":{"selector":{"viewId":"field"},"text":"secret","allowSensitiveInput":true}}""",
        ) as ToolCallParseResult.Rejected
        assertTrue(sensitive.message.contains("Unknown field"))
        assertFalse(BuiltInToolCatalog.modelInstruction.contains("confirmed:true"))
    }

    @Test
    fun `malformed and oversized tool intent fails closed`() {
        val malformed = parser.parse("""{"id":"x","name":"screen.click","arguments": }""")
        assertEquals("MALFORMED_TOOL_JSON", (malformed as ToolCallParseResult.Rejected).code)

        val oversized = "{\"name\":\"screen.click\",\"arguments\":{},\"padding\":\"" + "x".repeat(17_000) + "\"}"
        assertEquals("TOOL_CALL_TOO_LARGE", (parser.parse(oversized) as ToolCallParseResult.Rejected).code)
    }

    @Test
    fun `unknown tools selectors and shell injection are rejected`() {
        val rejected = listOf(
            """{"id":"x","name":"network.upload","arguments":{}}""",
            """{"id":"x","name":"screen.click","arguments":{}}""",
            """{"id":"x","name":"screen.click","arguments":{"path":[0,-1]}}""",
            """{"id":"x","name":"screen.click","arguments":{"path":["0"]}}""",
            """{"id":"x","name":"screen.scroll","arguments":{"forward":"true"}}""",
            """{"id":"x","name":"screen.type","arguments":{"viewId":"field","text":"old ambiguous shape"}}""",
            """{"id":"x","name":"system.global_action","arguments":{"action":"power"}}""", 
            """{"id":"x","name":"app.launch","arguments":{"package":"com.safe.app;id"}}""",
            """{"id":"x","name":"shell.operation","arguments":{"operation":"package.force_stop","arguments":{"package":"com.safe.app;id"}}}""",
            """{"id":"x","name":"shell.operation","arguments":{"operation":"device.info","arguments":{"extra":"id"}}}""",
        )
        rejected.forEach { source ->
            assertTrue(source, parser.parse(source) is ToolCallParseResult.Rejected)
        }
    }

    @Test
    fun `proposal telemetry records only coarse bounded outcomes`() {
        val accepted = parser.parse("""{"id":"m1","name":"screen.snapshot","arguments":{}}""")
        val rejected = parser.parse("""{"id":"m2","name":"unknown.tool","arguments":{}}""")
        val counters = ToolProposalCounters()
            .record(ToolCallParseResult.NotToolCall)
            .record(accepted)
            .record(rejected)
        assertEquals(3, counters.responsesExamined)
        assertEquals(1, counters.accepted)
        assertEquals(1, counters.rejected)
        assertEquals(1, counters.notToolCall)
        assertEquals("REJECTED_INVALID_TOOL_CALL", counters.lastOutcome)
        assertEquals(1, counters.rejectionCodes["INVALID_TOOL_CALL"])
        assertFalse(counters.toString().contains("unknown.tool"))
    }

    @Test
    fun `catalog and runtime expose the same unique tool names`() {
        assertEquals(15, BuiltInToolCatalog.definitions.size)
        assertEquals(
            BuiltInToolCatalog.definitions.size,
            BuiltInToolCatalog.definitions.map { it.name }.distinct().size,
        )
    }

    @Test
    fun `review target exposes only the sanitized value the user must see`() {
        val typed = ToolCallParser().parse(
            """{"id":"call-1","name":"screen.type","arguments":{"selector":{"viewId":"a:id/x"},"text":"হ্যালো\u202Eabc"}}""",
        ) as ToolCallParseResult.Accepted
        val target = BuiltInToolCatalog.reviewTarget(typed.call)
        org.junit.Assert.assertNotNull(target)
        org.junit.Assert.assertFalse(target!!.contains('\u202E'))
        org.junit.Assert.assertTrue(target.startsWith("হ্যালো"))

        val launch = ToolCallParser().parse(
            """{"id":"call-2","name":"app.launch","arguments":{"package":"com.example.app"}}""",
        ) as ToolCallParseResult.Accepted
        org.junit.Assert.assertEquals("com.example.app", BuiltInToolCatalog.reviewTarget(launch.call))

        val snapshot = ToolCallParser().parse(
            """{"id":"call-3","name":"screen.snapshot","arguments":{}}""",
        ) as ToolCallParseResult.Accepted
        org.junit.Assert.assertNull(BuiltInToolCatalog.reviewTarget(snapshot.call))
    }

    @Test
    fun `device tools accept only typed bounded arguments`() {
        val accepted = listOf(
            """{"id":"d1","name":"device.status","arguments":{}}""",
            """{"id":"d2","name":"settings.open","arguments":{"page":"wifi"}}""",
            """{"id":"d3","name":"timer.set","arguments":{"seconds":300,"label":"চা"}}""",
            """{"id":"d4","name":"alarm.set","arguments":{"hour":6,"minute":30}}""",
            """{"id":"d5","name":"torch.set","arguments":{"on":true}}""",
            """{"id":"d6","name":"volume.set","arguments":{"stream":"media","percent":40}}""",
            """{"id":"d7","name":"media.control","arguments":{"action":"next"}}""",
        )
        accepted.forEach { source ->
            assertTrue(source, parser.parse(source) is ToolCallParseResult.Accepted)
        }
        val rejected = listOf(
            """{"id":"r1","name":"device.status","arguments":{"x":1}}""",
            """{"id":"r2","name":"settings.open","arguments":{"page":"android.settings.DEVELOPMENT"}}""",
            """{"id":"r3","name":"timer.set","arguments":{"seconds":0}}""",
            """{"id":"r4","name":"timer.set","arguments":{"seconds":"300"}}""",
            """{"id":"r5","name":"timer.set","arguments":{"seconds":86401}}""",
            """{"id":"r6","name":"alarm.set","arguments":{"hour":24,"minute":0}}""",
            """{"id":"r7","name":"alarm.set","arguments":{"hour":7}}""",
            """{"id":"r8","name":"torch.set","arguments":{"on":"yes"}}""",
            """{"id":"r9","name":"volume.set","arguments":{"stream":"system","percent":50}}""",
            """{"id":"r10","name":"volume.set","arguments":{"stream":"media","percent":101}}""",
            """{"id":"r11","name":"media.control","arguments":{"action":"stop_all"}}""",
            """{"id":"r12","name":"timer.set","arguments":{"seconds":1.5}}""",
        )
        rejected.forEach { source ->
            assertTrue(source, parser.parse(source) is ToolCallParseResult.Rejected)
        }
    }

    @Test
    fun `device tools show the exact value under review`() {
        val alarm = parser.parse("""{"id":"d4","name":"alarm.set","arguments":{"hour":6,"minute":5}}""") as ToolCallParseResult.Accepted
        assertEquals("06:05", BuiltInToolCatalog.reviewTarget(alarm.call))
        assertTrue(alarm.definition.requiresConfirmation)
        val volume = parser.parse("""{"id":"d6","name":"volume.set","arguments":{"stream":"ring","percent":0}}""") as ToolCallParseResult.Accepted
        assertEquals("ring:0", BuiltInToolCatalog.reviewTarget(volume.call))
        val status = parser.parse("""{"id":"d1","name":"device.status","arguments":{}}""") as ToolCallParseResult.Accepted
        assertFalse(status.definition.requiresConfirmation)
        assertEquals(ToolRisk.READ_ONLY, status.definition.risk)
    }
}
