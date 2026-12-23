package dev.lai.runtime.agent

import dev.lai.runtime.automation.NodeSelector
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive

/**
 * Typed extraction of validated tool-call arguments.
 *
 * Extracted from AgentRuntime so the dispatch layer's argument contract —
 * which fields are required, what a selector must contain, how numbers and
 * booleans are read — is unit-testable without Android classes or any of the
 * concrete platform services AgentRuntime depends on. Malformed arguments
 * fail loudly here (missing required values throw); AgentRuntime converts
 * those failures into tool errors.
 */
internal object ToolArguments {

    fun selector(args: JsonObject, key: String? = null): NodeSelector {
        val source = key?.let { args[it] as? JsonObject } ?: args
        return NodeSelector(
            viewId = optionalString(source, "viewId"),
            text = optionalString(source, "text"),
            contentDescription = optionalString(source, "contentDescription"),
            path = source["path"]?.jsonArray?.map { it.jsonPrimitive.content.toInt() },
        ).also {
            require(it.viewId != null || it.text != null || it.contentDescription != null || it.path != null) {
                "A selector is required"
            }
        }
    }

    fun string(args: JsonObject, key: String): String = optionalString(args, key)
        ?: error("Missing string argument: $key")

    fun optionalString(args: JsonObject, key: String): String? =
        (args[key] as? JsonPrimitive)?.contentOrNull

    fun int(args: JsonObject, key: String): Int =
        (args[key] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: error("Missing number argument: $key")

    fun boolean(args: JsonObject, key: String): Boolean? =
        (args[key] as? JsonPrimitive)?.booleanOrNull
}
