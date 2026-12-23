package dev.lai.runtime.shell

/**
 * Converts structured operations into argument arrays. It intentionally has no
 * "raw command" escape hatch: model-authored strings never reach a shell parser.
 */
object ShellCommandPolicy {
    private val packageName = Regex("^[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z0-9_]+)+$")
    private val settingKey = Regex("^[a-zA-Z0-9_.-]{1,80}$")
    private val safeSettingKeys = setOf(
        "screen_brightness",
        "screen_brightness_mode",
        "accelerometer_rotation",
        "user_rotation",
        "font_scale",
    )
    private val safeKeyCodes = setOf("3", "4", "24", "25", "26", "85", "87", "88")

    /** Device identifiers that a model-proposed read must never return, even locally. */
    private val unreadableSettingKeys = setOf(
        "android_id",
        "bluetooth_address",
        "bluetooth_name",
        "enabled_accessibility_services",
        "default_input_method",
        "enabled_input_methods",
    )

    /** Each writable key accepts only values Android itself would treat as valid. */
    private val settingValueRules: Map<String, (String) -> Boolean> = mapOf(
        "screen_brightness" to { value -> value.toIntOrNull()?.let { it in 0..255 } == true },
        "screen_brightness_mode" to { value -> value == "0" || value == "1" },
        "accelerometer_rotation" to { value -> value == "0" || value == "1" },
        "user_rotation" to { value -> value.toIntOrNull()?.let { it in 0..3 } == true },
        "font_scale" to { value ->
            Regex("^[0-9](\\.[0-9]{1,2})?$").matches(value) && value.toDouble() in 0.85..2.0
        },
    )

    data class ApprovedCommand(
        val argv: List<String>,
        val requiresConfirmation: Boolean,
        val auditLabel: String,
    )

    fun compile(request: PrivilegedCommand): Result<ApprovedCommand> = runCatching {
        when (request.operation) {
            "device.info" -> ApprovedCommand(
                argv = listOf("getprop"),
                requiresConfirmation = false,
                auditLabel = "Read device properties",
            )

            "package.list_user" -> ApprovedCommand(
                argv = listOf("pm", "list", "packages", "-3"),
                requiresConfirmation = false,
                auditLabel = "List user applications",
            )

            "package.force_stop" -> {
                val packageValue = requirePackage(request.arguments["package"])
                ApprovedCommand(
                    argv = listOf("am", "force-stop", packageValue),
                    requiresConfirmation = true,
                    auditLabel = "Force-stop $packageValue",
                )
            }

            "package.install_existing" -> {
                val packageValue = requirePackage(request.arguments["package"])
                ApprovedCommand(
                    argv = listOf("cmd", "package", "install-existing", packageValue),
                    requiresConfirmation = true,
                    auditLabel = "Enable existing package $packageValue",
                )
            }

            "settings.get" -> {
                val namespace = requireNamespace(request.arguments["namespace"])
                val key = request.arguments["key"]?.takeIf(settingKey::matches)
                    ?: error("Invalid settings key")
                require(key !in unreadableSettingKeys) { "This setting identifies the device and cannot be read" }
                ApprovedCommand(
                    argv = listOf("settings", "get", namespace, key),
                    requiresConfirmation = false,
                    auditLabel = "Read $namespace/$key",
                )
            }

            "settings.put" -> {
                val namespace = requireNamespace(request.arguments["namespace"])
                val key = request.arguments["key"]?.takeIf { it in safeSettingKeys }
                    ?: error("Setting is not in the writable allowlist")
                val value = request.arguments["value"] ?: error("Missing value")
                require(settingValueRules.getValue(key)(value)) { "Value is outside the allowed range for $key" }
                ApprovedCommand(
                    argv = listOf("settings", "put", namespace, key, value),
                    requiresConfirmation = true,
                    auditLabel = "Change $namespace/$key",
                )
            }

            "input.keyevent" -> {
                val keyCode = request.arguments["keyCode"]?.takeIf { it in safeKeyCodes }
                    ?: error("Key code is not allowed")
                ApprovedCommand(
                    argv = listOf("input", "keyevent", keyCode),
                    requiresConfirmation = true,
                    auditLabel = "Send key event $keyCode",
                )
            }

            else -> error("Unsupported privileged operation: ${request.operation}")
        }
    }

    /**
     * Recognizes an argument vector that [compile] could have produced and recompiles it, so the
     * privileged process can refuse anything else. This is the second, independent check: even a
     * compromised app process cannot use the elevated service as a general command runner.
     */
    fun isApprovedArgv(argv: List<String>): Boolean {
        val request = recognize(argv) ?: return false
        return compile(request).getOrNull()?.argv == argv
    }

    private fun recognize(argv: List<String>): PrivilegedCommand? = when {
        argv == listOf("getprop") -> PrivilegedCommand("device.info")
        argv == listOf("pm", "list", "packages", "-3") -> PrivilegedCommand("package.list_user")
        argv.size == 3 && argv[0] == "am" && argv[1] == "force-stop" ->
            PrivilegedCommand("package.force_stop", mapOf("package" to argv[2]))
        argv.size == 4 && argv.take(3) == listOf("cmd", "package", "install-existing") ->
            PrivilegedCommand("package.install_existing", mapOf("package" to argv[3]))
        argv.size == 4 && argv[0] == "settings" && argv[1] == "get" ->
            PrivilegedCommand("settings.get", mapOf("namespace" to argv[2], "key" to argv[3]))
        argv.size == 5 && argv[0] == "settings" && argv[1] == "put" ->
            PrivilegedCommand("settings.put", mapOf("namespace" to argv[2], "key" to argv[3], "value" to argv[4]))
        argv.size == 3 && argv[0] == "input" && argv[1] == "keyevent" ->
            PrivilegedCommand("input.keyevent", mapOf("keyCode" to argv[2]))
        else -> null
    }

    private fun requirePackage(value: String?): String =
        value?.takeIf(packageName::matches) ?: error("Invalid package name")

    private fun requireNamespace(value: String?): String =
        value?.takeIf { it in setOf("system", "secure", "global") }
            ?: error("Invalid settings namespace")
}
