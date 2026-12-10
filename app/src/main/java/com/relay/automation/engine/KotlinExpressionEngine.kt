package com.relay.automation.engine

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.URLEncoder
import java.util.Base64
import java.util.Locale

/**
 * 100% pure-Kotlin, zero-reflection sandboxed expression engine.
 * Replaces Mozilla Rhino to eliminate LiveConnect/reflection escape vectors
 * and minimize memory & APK footprint.
 *
 * Supports:
 * - Inline template blocks: `{{@prev | default(Relay Ready) | trim | upper}} [{{@prev | trim | len}} chars]`
 * - Standalone pipe expressions: `@prev | trim | upper | take(50)`
 * - Safe built-in filters: trim, upper, lower, len, reverse, lines, words,
 *   urlencode, b64encode, b64decode, default(val), replace(old, new),
 *   prefix(s), suffix(s), take(n), drop(n), math, json(a.b.0)
 */
object KotlinExpressionEngine {
    private const val MAX_INPUT_CHARS = 512_000
    private const val MAX_PIPE_STEPS = 32
    private val templateBlockRegex = Regex("""\{\{(.*?)\}\}""", RegexOption.DOT_MATCHES_ALL)
    private val whitespaceRegex = Regex("\\s+")

    fun evaluate(expression: String, ctx: ExecutionContext): String {
        val expr = expression.trim()
        if (expr.isEmpty()) return ctx.lastOutput.asString()

        return if (templateBlockRegex.containsMatchIn(expr)) {
            templateBlockRegex.replace(expr) { match ->
                evalPipeline(match.groupValues[1], ctx)
            }
        } else {
            evalPipeline(expr, ctx)
        }
    }

    private fun evalPipeline(rawPipeline: String, ctx: ExecutionContext): String {
        val segments = splitPipes(rawPipeline).take(MAX_PIPE_STEPS)
        if (segments.isEmpty()) return ""

        var value = ExpressionResolver.resolve(segments.first().trim(), ctx).take(MAX_INPUT_CHARS)
        for (i in 1 until segments.size) {
            value = applyFilter(value, segments[i].trim(), ctx).take(MAX_INPUT_CHARS)
        }
        return value
    }

    private fun applyFilter(current: String, filterRaw: String, ctx: ExecutionContext): String {
        if (filterRaw.isEmpty()) return current
        val openIdx = filterRaw.indexOf('(')
        val name: String
        val rawArg: String
        if (openIdx > 0 && filterRaw.endsWith(")")) {
            name = filterRaw.substring(0, openIdx).trim().lowercase(Locale.US)
            rawArg = filterRaw.substring(openIdx + 1, filterRaw.length - 1)
        } else {
            name = filterRaw.lowercase(Locale.US)
            rawArg = ""
        }

        return when (name) {
            "trim" -> current.trim()
            "upper", "uppercase" -> current.uppercase(Locale.getDefault())
            "lower", "lowercase" -> current.lowercase(Locale.getDefault())
            "len", "length" -> current.length.toString()
            "reverse" -> current.reversed()
            "lines" -> current.lines().count { it.isNotEmpty() }.toString()
            "words" -> current.trim().split(whitespaceRegex).count { it.isNotEmpty() }.toString()
            "urlencode" -> URLEncoder.encode(current, "UTF-8")
            "b64encode" -> Base64.getEncoder().encodeToString(current.toByteArray(Charsets.UTF_8))
            "b64decode" -> runCatching {
                String(Base64.getDecoder().decode(current.trim()), Charsets.UTF_8)
            }.getOrDefault("")
            "default" -> current.ifBlank { ExpressionResolver.resolve(unquote(rawArg), ctx) }
            "prefix" -> ExpressionResolver.resolve(unquote(rawArg), ctx) + current
            "suffix" -> current + ExpressionResolver.resolve(unquote(rawArg), ctx)
            "take" -> current.take(rawArg.trim().toIntOrNull()?.coerceIn(0, MAX_INPUT_CHARS) ?: current.length)
            "drop" -> current.drop(rawArg.trim().toIntOrNull()?.coerceIn(0, MAX_INPUT_CHARS) ?: 0)
            "replace" -> {
                val args = splitArgs(rawArg)
                val target = ExpressionResolver.resolve(unquote(args.getOrNull(0).orEmpty()), ctx)
                val replacement = ExpressionResolver.resolve(unquote(args.getOrNull(1).orEmpty()), ctx)
                if (target.isEmpty()) current else current.replace(target, replacement)
            }
            "math" -> {
                val expr = if (rawArg.isNotBlank()) ExpressionResolver.resolve(rawArg, ctx) else current
                val num = ExpressionResolver.evalMath(expr)
                if (num % 1.0 == 0.0) num.toLong().toString() else num.toString()
            }
            "json" -> extractJsonPath(current, ExpressionResolver.resolve(unquote(rawArg), ctx))
            else -> current
        }
    }

    private fun extractJsonPath(rawJson: String, path: String): String {
        val root = runCatching { Json.parseToJsonElement(rawJson) }.getOrNull() ?: return ""
        var cur = root
        for (seg in path.split('.').filter { it.isNotBlank() }) {
            cur = when (cur) {
                is JsonObject -> cur[seg] ?: JsonNull
                is JsonArray -> seg.toIntOrNull()?.let { cur.getOrNull(it) } ?: JsonNull
                else -> JsonNull
            }
        }
        return when (cur) {
            is JsonPrimitive -> cur.content
            is JsonNull -> ""
            else -> cur.toString()
        }
    }

    private fun splitPipes(input: String): List<String> {
        val out = mutableListOf<String>()
        val sb = StringBuilder()
        var depth = 0
        var inQuotes = false
        var quoteChar = '"'
        for (ch in input) {
            when {
                inQuotes -> {
                    sb.append(ch)
                    if (ch == quoteChar) inQuotes = false
                }
                ch == '"' || ch == '\'' -> {
                    inQuotes = true
                    quoteChar = ch
                    sb.append(ch)
                }
                ch == '(' -> {
                    depth++
                    sb.append(ch)
                }
                ch == ')' -> {
                    if (depth > 0) depth--
                    sb.append(ch)
                }
                ch == '|' && depth == 0 -> {
                    out.add(sb.toString())
                    sb.clear()
                }
                else -> sb.append(ch)
            }
        }
        out.add(sb.toString())
        return out
    }

    private fun splitArgs(input: String): List<String> {
        val out = mutableListOf<String>()
        val sb = StringBuilder()
        var inQuotes = false
        var quoteChar = '"'
        for (ch in input) {
            when {
                inQuotes -> {
                    sb.append(ch)
                    if (ch == quoteChar) inQuotes = false
                }
                ch == '"' || ch == '\'' -> {
                    inQuotes = true
                    quoteChar = ch
                    sb.append(ch)
                }
                ch == ',' -> {
                    out.add(sb.toString().trim())
                    sb.clear()
                }
                else -> sb.append(ch)
            }
        }
        if (sb.isNotEmpty()) out.add(sb.toString().trim())
        return out
    }

    private fun unquote(s: String): String {
        val t = s.trim()
        return if (t.length >= 2 && ((t.startsWith("\"") && t.endsWith("\"")) || (t.startsWith("'") && t.endsWith("'")))) {
            t.substring(1, t.length - 1)
        } else t
    }
}
