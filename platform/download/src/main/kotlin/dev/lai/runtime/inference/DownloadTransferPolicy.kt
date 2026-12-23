package dev.lai.runtime.inference

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CancellationException

// Pure-JVM transfer rules for model downloads. Kept free of Android and OkHttp types so they are
// unit-testable on the JVM; ModelRepository owns the network and file authority.

internal class StreamLimitExceededException(message: String) : IOException(message)

/**
 * Copies an untrusted stream without ever writing beyond [maxTotalBytes]. The bound is checked
 * before each write, so a missing or deceptive length cannot consume the device storage reserve.
 */
internal fun copyBounded(
    input: InputStream,
    output: OutputStream,
    base: Long,
    maxTotalBytes: Long,
    progressStepBytes: Long = 512L * 1024L,
    stillWanted: () -> Boolean = { true },
    onProgress: (Long) -> Unit = {},
): Long {
    require(base >= 0L) { "Base byte count must not be negative" }
    require(maxTotalBytes >= base) { "Transfer limit must include existing bytes" }
    require(progressStepBytes > 0L) { "Progress step must be positive" }

    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var transferred = base
    var lastReport = base
    while (true) {
        if (!stillWanted()) throw CancellationException("Transfer was stopped")
        val read = input.read(buffer)
        if (read < 0) break
        if (read == 0) continue
        if (read.toLong() > maxTotalBytes - transferred) {
            throw StreamLimitExceededException("Model stream exceeded the $maxTotalBytes-byte transfer limit")
        }
        output.write(buffer, 0, read)
        transferred += read
        if (transferred - lastReport >= progressStepBytes) {
            onProgress(transferred)
            lastReport = transferred
        }
    }
    onProgress(transferred)
    return transferred
}

internal enum class ResumeDecision { FRESH, APPEND, RESTART_STAGING }

/** Parses the first byte offset of `Content-Range: bytes <start>-<end>/<total>`; null when absent or malformed. */
internal fun parseContentRangeStart(header: String?): Long? {
    val match = CONTENT_RANGE.matchEntire(header?.trim() ?: return null) ?: return null
    return match.groupValues[1].toLongOrNull()
}

/**
 * Decides how a response may be written to an existing staging file. Appending is safe only when
 * the server answered 206 *and* the range starts exactly where the staging file ends.
 */
internal fun decideResume(existingBytes: Long, responseCode: Int, contentRangeStart: Long?): ResumeDecision = when {
    existingBytes <= 0L -> ResumeDecision.FRESH
    responseCode == 206 && contentRangeStart == existingBytes -> ResumeDecision.APPEND
    responseCode == 206 || responseCode == 416 -> ResumeDecision.RESTART_STAGING
    else -> ResumeDecision.FRESH
}

/** Like [runCatching], but never turns coroutine cancellation into an ordinary failure value. */
internal inline fun <T> runCatchingCancellable(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (error: Throwable) {
    Result.failure(error)
}

private val CONTENT_RANGE = Regex("^bytes\\s+(\\d+)-(\\d+)/(\\d+|\\*)$", RegexOption.IGNORE_CASE)
