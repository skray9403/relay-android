package com.relay.automation.engine

import android.content.ClipboardManager
import android.content.Context
import android.net.wifi.WifiManager
import android.os.BatteryManager
import com.relay.automation.model.TypedValue
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ExecutionContext(
    val appContext: Context,
    val initialInput: TypedValue = TypedValue.Empty,
    val globalVars: MutableMap<String, String> = mutableMapOf(),
    val localVars: MutableMap<String, String> = mutableMapOf(),
    val blockOutputs: MutableMap<String, TypedValue> = mutableMapOf(),
    val isUntrustedExternal: Boolean = false,
    val allowExternalPrivileged: Boolean = false
) {
    var lastOutput: TypedValue = initialInput
}

object ExpressionResolver {
    private val tokenRegex = Regex("""(@prev|@[a-zA-Z0-9_-]+|%[a-zA-Z0-9_]+)""")

    fun resolve(template: String, ctx: ExecutionContext): String {
        if (template.isEmpty()) return ""
        return tokenRegex.replace(template) { match ->
            val token = match.value
            when {
                token == "@prev" -> ctx.lastOutput.asString()
                token.startsWith("@") -> {
                    val id = token.removePrefix("@")
                    ctx.blockOutputs[id]?.asString() ?: ""
                }
                token.startsWith("%") -> {
                    val key = token.removePrefix("%")
                    resolveVariable(key, ctx)
                }
                else -> token
            }
        }
    }

    private fun resolveVariable(key: String, ctx: ExecutionContext): String {
        ctx.localVars[key]?.let { return it }
        ctx.globalVars[key]?.let { return it }
        return when (key.lowercase(Locale.US)) {
            "share_input", "input" -> ctx.initialInput.asString()
            "time" -> SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
            "date" -> SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
            "timestamp" -> System.currentTimeMillis().toString()
            "battery" -> {
                val bm = ctx.appContext.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
                (bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1).toString()
            }
            "wifi_ssid" -> {
                val wm = ctx.appContext.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                @Suppress("DEPRECATION")
                wm?.connectionInfo?.ssid?.trim('"') ?: ""
            }
            "clipboard" -> {
                val cm = ctx.appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.primaryClip?.getItemAt(0)?.coerceToText(ctx.appContext)?.toString() ?: ""
            }
            else -> ""
        }
    }

    fun compare(left: String, operator: String, right: String): Boolean {
        return when (operator.lowercase(Locale.US)) {
            "equals", "==" -> left == right
            "not_equals", "!=" -> left != right
            "contains" -> left.contains(right, ignoreCase = true)
            "regex" -> runCatching { Regex(right).containsMatchIn(left) }.getOrDefault(false)
            "gt", ">" -> (left.toDoubleOrNull() ?: 0.0) > (right.toDoubleOrNull() ?: 0.0)
            "lt", "<" -> (left.toDoubleOrNull() ?: 0.0) < (right.toDoubleOrNull() ?: 0.0)
            "is_empty" -> left.isBlank()
            else -> left == right
        }
    }

    fun evalMath(expr: String): Double = MathParser(expr.replace(" ", "")).parseExpression()

    private class MathParser(private val tokens: String) {
        private var pos = 0

        fun parseExpression(): Double {
            var value = parseTerm()
            while (pos < tokens.length) {
                when (tokens[pos]) {
                    '+' -> { pos++; value += parseTerm() }
                    '-' -> { pos++; value -= parseTerm() }
                    else -> break
                }
            }
            return value
        }

        private fun parseTerm(): Double {
            var value = parseFactor()
            while (pos < tokens.length) {
                when (tokens[pos]) {
                    '*' -> { pos++; value *= parseFactor() }
                    '/' -> {
                        pos++
                        val d = parseFactor()
                        value = if (d == 0.0) Double.NaN else value / d
                    }
                    else -> break
                }
            }
            return value
        }

        private fun parseFactor(): Double {
            if (pos < tokens.length && tokens[pos] == '-') {
                pos++
                return -parseFactor()
            }
            if (pos < tokens.length && tokens[pos] == '(') {
                pos++
                val v = parseExpression()
                if (pos < tokens.length && tokens[pos] == ')') pos++
                return v
            }
            val start = pos
            while (pos < tokens.length && (tokens[pos].isDigit() || tokens[pos] == '.')) pos++
            return tokens.substring(start, pos).toDoubleOrNull() ?: 0.0
        }
    }
}
