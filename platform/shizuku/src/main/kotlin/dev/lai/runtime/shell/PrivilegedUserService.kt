package dev.lai.runtime.shell

import android.content.Context
import android.os.Binder
import androidx.annotation.Keep
import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Runs in Shizuku's shell/root UserService process, not the application process. */
@Keep
class PrivilegedUserService() : IPrivilegedService.Stub() {
    /** App id (uid without the Android user part) of the LAI package; null when Shizuku gave no context. */
    private var ownerAppId: Int? = null

    @Keep
    constructor(context: Context) : this() {
        ownerAppId = context.applicationInfo?.uid?.let { it % PER_USER_RANGE }
    }

    override fun execute(argv: Array<out String>, timeoutMs: Long, outputLimit: Int): String {
        // Defense in depth: this process runs as shell/root, so it re-checks both who is calling
        // and what is asked instead of trusting the app-side policy alone.
        ownerAppId?.let { owner ->
            if (Binder.getCallingUid() % PER_USER_RANGE != owner) {
                throw SecurityException("Caller is not the LAI application")
            }
        }
        require(argv.isNotEmpty()) { "Empty command" }
        require(argv.size <= 16) { "Too many command arguments" }
        if (!ShellCommandPolicy.isApprovedArgv(argv.toList())) {
            throw SecurityException("Command is not an allowlisted LAI operation")
        }
        val limit = outputLimit.coerceIn(1_024, 64 * 1_024)
        val process = ProcessBuilder(argv.toList()).start()
        val stdout = BoundedBuffer(limit)
        val stderr = BoundedBuffer(limit)
        val outThread = drainAsync(process.inputStream, stdout)
        val errThread = drainAsync(process.errorStream, stderr)
        val completed = process.waitFor(timeoutMs.coerceIn(1_000, 30_000), TimeUnit.MILLISECONDS)
        if (!completed) process.destroyForcibly()
        outThread.join(1_000)
        errThread.join(1_000)
        return ShellResultJson.encode(
            ShellResult(
                exitCode = if (completed) process.exitValue() else -1,
                stdout = stdout.value(),
                stderr = stderr.value(),
                timedOut = !completed,
            ),
        )
    }

    override fun destroy() {
        System.exit(0)
    }

    private fun drainAsync(input: InputStream, destination: BoundedBuffer): Thread = thread(
        start = true,
        isDaemon = true,
        name = "lai-command-stream",
    ) {
        input.use {
            val buffer = ByteArray(4 * 1024)
            while (true) {
                val count = it.read(buffer)
                if (count < 0) break
                destination.append(buffer, count)
            }
        }
    }

    private companion object {
        /** android.os.UserHandle.PER_USER_RANGE */
        const val PER_USER_RANGE = 100_000
    }

    private class BoundedBuffer(private val limit: Int) {
        private val data = java.io.ByteArrayOutputStream(limit)

        @Synchronized
        fun append(bytes: ByteArray, count: Int) {
            val accepted = minOf(count, limit - data.size())
            if (accepted > 0) data.write(bytes, 0, accepted)
        }

        @Synchronized
        fun value(): String = data.toString(Charsets.UTF_8.name())
    }
}
