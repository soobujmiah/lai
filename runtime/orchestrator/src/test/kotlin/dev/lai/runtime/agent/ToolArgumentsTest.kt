package dev.lai.runtime.agent

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class ToolArgumentsTest {

    private fun args(block: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) = buildJsonObject(block)

    @Test
    fun selectorFromTopLevelArguments() {
        val selector = ToolArguments.selector(args {
            put("viewId", "com.example:id/login")
            put("text", "Log in")
        })
        assertEquals("com.example:id/login", selector.viewId)
        assertEquals("Log in", selector.text)
        assertNull(selector.path)
    }

    @Test
    fun selectorFromNestedKeyWithPath() {
        val selector = ToolArguments.selector(
            args {
                put(
                    "selector",
                    buildJsonObject {
                        put("path", JsonArray(listOf(JsonPrimitive(1), JsonPrimitive(2), JsonPrimitive(0))))
                    },
                )
            },
            "selector",
        )
        assertEquals(listOf(1, 2, 0), selector.path)
    }

    @Test
    fun selectorWithNoIdentifyingFieldIsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            ToolArguments.selector(args { put("unrelated", "x") })
        }
    }

    @Test
    fun selectorWithMissingNestedObjectIsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            ToolArguments.selector(args { put("present", true) }, "selector")
        }
    }

    @Test
    fun stringReadsPresentAndRejectsMissing() {
        val a = args { put("package", "com.example") }
        assertEquals("com.example", ToolArguments.string(a, "package"))
        val error = assertThrows(IllegalStateException::class.java) { ToolArguments.string(a, "missing") }
        assertEquals("Missing string argument: missing", error.message)
    }

    @Test
    fun optionalStringReturnsNullForMissingOrNonString() {
        val a = args {
            put("label", "tea")
            put("count", 3)
            put("nested", JsonObject(mapOf("x" to JsonPrimitive(1))))
        }
        assertEquals("tea", ToolArguments.optionalString(a, "label"))
        // Number primitives expose their literal content, matching the original
        // AgentRuntime extraction (contentOrNull); only missing keys and
        // non-primitive values yield null.
        assertEquals("3", ToolArguments.optionalString(a, "count"))
        assertNull(ToolArguments.optionalString(a, "absent"))
        assertNull(ToolArguments.optionalString(a, "nested"))
    }

    @Test
    fun intParsesNumbersAndRejectsMissingOrText() {
        val a = args {
            put("seconds", 30)
            put("name", "thirty")
        }
        assertEquals(30, ToolArguments.int(a, "seconds"))
        assertThrows(IllegalStateException::class.java) { ToolArguments.int(a, "name") }
        assertThrows(IllegalStateException::class.java) { ToolArguments.int(a, "absent") }
    }

    @Test
    fun booleanReadsTrueFalseAndNullWhenAbsentOrWrongType() {
        val a = args {
            put("on", true)
            put("forward", false)
            put("word", "yes")
        }
        assertEquals(true, ToolArguments.boolean(a, "on"))
        assertEquals(false, ToolArguments.boolean(a, "forward"))
        assertNull(ToolArguments.boolean(a, "word"))
        assertNull(ToolArguments.boolean(a, "absent"))
    }
}
