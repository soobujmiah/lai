package dev.lai.runtime.inference

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.concurrent.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ResumeDecisionTest {
    @Test
    fun `parses a standard content range`() {
        assertEquals(1024L, parseContentRangeStart("bytes 1024-2047/4096"))
        assertEquals(0L, parseContentRangeStart("Bytes 0-9/*"))
    }

    @Test
    fun `rejects malformed content ranges`() {
        assertNull(parseContentRangeStart(null))
        assertNull(parseContentRangeStart("bytes */4096"))
        assertNull(parseContentRangeStart("items 1-2/3"))
        assertNull(parseContentRangeStart("bytes -5-10/20"))
    }

    @Test
    fun `fresh download ignores range metadata`() {
        assertEquals(ResumeDecision.FRESH, decideResume(0, 200, null))
        assertEquals(ResumeDecision.FRESH, decideResume(0, 206, 0))
    }

    @Test
    fun `appends only when the server resumes at the exact staged offset`() {
        assertEquals(ResumeDecision.APPEND, decideResume(500, 206, 500))
    }

    @Test
    fun `a partial response at the wrong offset restarts staging instead of splicing bytes`() {
        assertEquals(ResumeDecision.RESTART_STAGING, decideResume(500, 206, 0))
        assertEquals(ResumeDecision.RESTART_STAGING, decideResume(500, 206, null))
    }

    @Test
    fun `range not satisfiable restarts staging`() {
        assertEquals(ResumeDecision.RESTART_STAGING, decideResume(500, 416, null))
    }

    @Test
    fun `a full response to a range request rewrites from zero`() {
        assertEquals(ResumeDecision.FRESH, decideResume(500, 200, null))
    }

    @Test
    fun `copy stops promptly once the transfer is no longer wanted`() {
        var reads = 0
        val input = object : java.io.InputStream() {
            override fun read(): Int = 1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                reads++
                return len
            }
        }
        var wanted = true
        assertThrows(CancellationException::class.java) {
            copyBounded(
                input = input,
                output = ByteArrayOutputStream(),
                base = 0,
                maxTotalBytes = Long.MAX_VALUE,
                stillWanted = { wanted.also { if (reads >= 3) wanted = false } },
            )
        }
        assertTrue("copy kept reading after cancellation", reads <= 4)
    }

    @Test
    fun `cancellation is rethrown rather than captured as a failure value`() {
        assertThrows(CancellationException::class.java) {
            runCatchingCancellable<Unit> { throw CancellationException("stopped") }
        }
        val failure = runCatchingCancellable<Unit> { error("boom") }
        assertTrue(failure.isFailure)
        assertEquals(3L, copyBounded(ByteArrayInputStream(byteArrayOf(1, 2, 3)), ByteArrayOutputStream(), 0, 3))
    }
}
