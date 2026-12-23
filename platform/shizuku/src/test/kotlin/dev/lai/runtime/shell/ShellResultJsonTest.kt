package dev.lai.runtime.shell

import kotlinx.serialization.SerializationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellResultJsonTest {

    @Test
    fun roundTripPreservesAllFields() {
        val original = ShellResult(exitCode = 3, stdout = "hello\nworld", stderr = "warn!", timedOut = true)
        assertEquals(original, ShellResultJson.decode(ShellResultJson.encode(original)))
    }

    @Test
    fun timeoutResultRoundTripsWithMinusOneExitCode() {
        val original = ShellResult(exitCode = -1, stdout = "", stderr = "", timedOut = true)
        val decoded = ShellResultJson.decode(ShellResultJson.encode(original))
        assertEquals(original, decoded)
        assertTrue(decoded.timedOut)
    }

    @Test
    fun missingOptionalFieldsDecodeAsDefaults() {
        // The privileged service historically always sent every field, but the
        // old optString/optBoolean reads tolerated their absence; keep that.
        val decoded = ShellResultJson.decode("""{"exitCode":0}""")
        assertEquals(ShellResult(0, "", "", false), decoded)
    }

    @Test
    fun unknownKeysAreIgnored() {
        val decoded = ShellResultJson.decode("""{"exitCode":2,"stdout":"x","futureField":42}""")
        assertEquals(2, decoded.exitCode)
        assertEquals("x", decoded.stdout)
    }

    @Test
    fun missingExitCodeFailsLoudly() {
        assertThrows(SerializationException::class.java) {
            ShellResultJson.decode("""{"stdout":"x"}""")
        }
    }

    @Test
    fun malformedJsonFailsLoudly() {
        assertThrows(SerializationException::class.java) {
            ShellResultJson.decode("not json at all")
        }
    }

    @Test
    fun unicodeAndQuotesInOutputSurviveRoundTrip() {
        val original = ShellResult(
            exitCode = 0,
            stdout = "হ্যালো \"world\" \\ tab\t",
            stderr = "ত্রুটি: ✓",
            timedOut = false,
        )
        assertEquals(original, ShellResultJson.decode(ShellResultJson.encode(original)))
    }
}
