package dev.lai.runtime.shell

import dev.lai.runtime.core.LaiJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString

/**
 * Wire codec for the Shizuku UserService result channel.
 *
 * The privileged service process and the app process exchange results as JSON
 * strings over the binder. This object is the single definition of that wire
 * format (previously inline `org.json` calls on both sides, untestable on the
 * JVM). Decoding is tolerant exactly where the old `optString`/`optBoolean`
 * calls were: missing stdout/stderr decode as empty and missing timedOut as
 * false, unknown keys are ignored, but a missing exitCode or malformed JSON
 * fails loudly instead of silently fabricating a result.
 */
internal object ShellResultJson {

    @Serializable
    private data class Wire(
        val exitCode: Int,
        val stdout: String = "",
        val stderr: String = "",
        val timedOut: Boolean = false,
    )

    fun encode(result: ShellResult): String = LaiJson.encodeToString(
        Wire(result.exitCode, result.stdout, result.stderr, result.timedOut),
    )

    fun decode(json: String): ShellResult {
        val wire = LaiJson.decodeFromString<Wire>(json)
        return ShellResult(wire.exitCode, wire.stdout, wire.stderr, wire.timedOut)
    }
}
