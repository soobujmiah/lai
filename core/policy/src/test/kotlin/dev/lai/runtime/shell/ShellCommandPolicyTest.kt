package dev.lai.runtime.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellCommandPolicyTest {
    @Test
    fun `force stop accepts package and requires confirmation`() {
        val command = ShellCommandPolicy.compile(
            PrivilegedCommand("package.force_stop", mapOf("package" to "com.example.app")),
        ).getOrThrow()
        assertEquals(listOf("am", "force-stop", "com.example.app"), command.argv)
        assertTrue(command.requiresConfirmation)
    }

    @Test
    fun `package shell injection is rejected`() {
        assertTrue(
            ShellCommandPolicy.compile(
                PrivilegedCommand("package.force_stop", mapOf("package" to "com.safe.app;id")),
            ).isFailure,
        )
    }

    @Test
    fun `arbitrary operation is rejected`() {
        assertTrue(ShellCommandPolicy.compile(PrivilegedCommand("raw", mapOf("command" to "id"))).isFailure)
    }

    @Test
    fun `writing unknown setting is rejected`() {
        val result = ShellCommandPolicy.compile(
            PrivilegedCommand(
                "settings.put",
                mapOf("namespace" to "secure", "key" to "enabled_accessibility_services", "value" to "x"),
            ),
        )
        assertTrue(result.isFailure)
    }

    @Test
    fun `privileged process accepts exactly the argv shapes the compiler produces`() {
        val requests = listOf(
            PrivilegedCommand("device.info"),
            PrivilegedCommand("package.list_user"),
            PrivilegedCommand("package.force_stop", mapOf("package" to "com.example.app")),
            PrivilegedCommand("package.install_existing", mapOf("package" to "com.example.app")),
            PrivilegedCommand("settings.get", mapOf("namespace" to "system", "key" to "screen_brightness")),
            PrivilegedCommand(
                "settings.put",
                mapOf("namespace" to "system", "key" to "screen_brightness", "value" to "128"),
            ),
            PrivilegedCommand("input.keyevent", mapOf("keyCode" to "4")),
        )
        requests.forEach { request ->
            val argv = ShellCommandPolicy.compile(request).getOrThrow().argv
            assertTrue("$argv should be approved", ShellCommandPolicy.isApprovedArgv(argv))
        }
    }

    @Test
    fun `privileged process rejects arbitrary or smuggled argv`() {
        val rejected = listOf(
            listOf("sh", "-c", "id"),
            listOf("id"),
            listOf("am", "force-stop", "com.safe.app;reboot"),
            listOf("am", "start", "com.example.app"),
            listOf("settings", "put", "secure", "enabled_accessibility_services", "x"),
            listOf("settings", "put", "system", "screen_brightness", "128", "extra"),
            listOf("input", "keyevent", "KEYCODE_POWER"),
            listOf("getprop", "ro.serialno", "x"),
            emptyList(),
        )
        rejected.forEach { argv ->
            assertTrue("$argv should be rejected", !ShellCommandPolicy.isApprovedArgv(argv))
        }
    }

    @Test
    fun `writable settings only accept values in their valid range`() {
        fun put(key: String, value: String) = ShellCommandPolicy.compile(
            PrivilegedCommand("settings.put", mapOf("namespace" to "system", "key" to key, "value" to value)),
        )
        assertTrue(put("screen_brightness", "255").isSuccess)
        assertTrue(put("screen_brightness", "256").isFailure)
        assertTrue(put("screen_brightness", "-1").isFailure)
        assertTrue(put("screen_brightness_mode", "2").isFailure)
        assertTrue(put("user_rotation", "3").isSuccess)
        assertTrue(put("user_rotation", "4").isFailure)
        assertTrue(put("font_scale", "1.15").isSuccess)
        assertTrue(put("font_scale", "9").isFailure)
        assertTrue(put("font_scale", "1e3").isFailure)
    }

    @Test
    fun `device identifier settings cannot be read`() {
        val result = ShellCommandPolicy.compile(
            PrivilegedCommand("settings.get", mapOf("namespace" to "secure", "key" to "android_id")),
        )
        assertTrue(result.isFailure)
    }
}
