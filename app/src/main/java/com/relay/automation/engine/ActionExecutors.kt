package com.relay.automation.engine

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.util.Base64
import android.view.KeyEvent
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.relay.automation.backend.*
import com.relay.automation.data.RelayHttpClient
import com.relay.automation.data.RelayRepository
import com.relay.automation.model.ActionBlock
import com.relay.automation.model.TypedValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URI
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit

class ActionExecutors(
    private val context: Context,
    private val repository: RelayRepository,
    private val promptBus: InteractivePromptBus
) {
    private val httpClient get() = RelayHttpClient.client
    private val mainHandler = Handler(Looper.getMainLooper())
    private var torchEnabled = false
    @Volatile
    private var sharedTts: TextToSpeech? = null
    @Volatile
    private var ttsReady = false

    suspend fun execute(block: ActionBlock, ctx: ExecutionContext): TypedValue = when (block) {
        is ActionBlock.SetVariable -> {
            val value = ExpressionResolver.resolve(block.valueExpr, ctx)
            val clean = block.name.trim().removePrefix("%")
            if (block.isGlobal) {
                ctx.globalVars[clean] = value
                repository.setVariable(clean, value)
            } else {
                ctx.localVars[clean] = value
            }
            TypedValue.Text(value)
        }

        is ActionBlock.ChooseMenu -> {
            val chosen = promptBus.askMenu(block.prompt, block.options)
                ?: throw IllegalStateException("Menu cancelled")
            TypedValue.Text(chosen)
        }

        is ActionBlock.AskInput -> {
            val input = promptBus.askInput(block.prompt, ExpressionResolver.resolve(block.defaultValue, ctx))
                ?: throw IllegalStateException("Input cancelled")
            TypedValue.Text(input)
        }

        is ActionBlock.SetRingerMode -> {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.ringerMode = when (block.mode.uppercase(Locale.US)) {
                "SILENT" -> AudioManager.RINGER_MODE_SILENT
                "VIBRATE" -> AudioManager.RINGER_MODE_VIBRATE
                else -> AudioManager.RINGER_MODE_NORMAL
            }
            TypedValue.Text(block.mode)
        }

        is ActionBlock.SetDnd -> {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (!nm.isNotificationPolicyAccessGranted) {
                throw SecurityException("Grant Do Not Disturb Access in Settings")
            }
            val filter = when (block.mode.uppercase(Locale.US)) {
                "OFF" -> NotificationManager.INTERRUPTION_FILTER_ALL
                "ALARMS" -> NotificationManager.INTERRUPTION_FILTER_ALARMS
                "NONE" -> NotificationManager.INTERRUPTION_FILTER_NONE
                else -> NotificationManager.INTERRUPTION_FILTER_PRIORITY
            }
            nm.setInterruptionFilter(filter)
            TypedValue.Text(block.mode)
        }

        is ActionBlock.SetVolume -> {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val streamType = when (block.stream.uppercase(Locale.US)) {
                "RING" -> AudioManager.STREAM_RING
                "ALARM" -> AudioManager.STREAM_ALARM
                "NOTIFICATION" -> AudioManager.STREAM_NOTIFICATION
                else -> AudioManager.STREAM_MUSIC
            }
            val max = am.getStreamMaxVolume(streamType)
            val target = ((block.percent.coerceIn(0, 100) / 100f) * max).toInt()
            am.setStreamVolume(streamType, target, 0)
            TypedValue.Number(block.percent.toDouble())
        }

        is ActionBlock.SetBrightness -> {
            if (!Settings.System.canWrite(context)) {
                throw SecurityException("Grant Modify System Settings permission")
            }
            if (block.auto) {
                Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC)
            } else {
                Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
                val value = ((block.percent.coerceIn(1, 100) / 100f) * 255f).toInt()
                Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, value)
            }
            TypedValue.Number(block.percent.toDouble())
        }

        is ActionBlock.ToggleFlashlight -> {
            val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val cameraId = cm.cameraIdList.firstOrNull { id ->
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: throw IllegalStateException("No camera flash available")
            val next = when (block.state.uppercase(Locale.US)) {
                "ON" -> true
                "OFF" -> false
                else -> !torchEnabled
            }
            cm.setTorchMode(cameraId, next)
            torchEnabled = next
            TypedValue.Bool(next)
        }

        is ActionBlock.MediaControl -> {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val keyCode = when (block.command.uppercase(Locale.US)) {
                "NEXT" -> KeyEvent.KEYCODE_MEDIA_NEXT
                "PREVIOUS" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
                else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            }
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
            TypedValue.Text(block.command)
        }

        is ActionBlock.Vibrate -> {
            @Suppress("DEPRECATION")
            val vib = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            vib?.vibrate(VibrationEffect.createOneShot(block.durationMs.coerceIn(20L, 5000L), VibrationEffect.DEFAULT_AMPLITUDE))
            TypedValue.Empty
        }

        is ActionBlock.SpeakText -> {
            val text = ExpressionResolver.resolve(block.textExpr, ctx)
            withContext(Dispatchers.Main) {
                val existing = sharedTts
                if (existing != null && ttsReady) {
                    existing.speak(text, TextToSpeech.QUEUE_FLUSH, null, "relay_tts")
                } else {
                    sharedTts?.shutdown()
                    ttsReady = false
                    sharedTts = TextToSpeech(context.applicationContext) { status ->
                        if (status == TextToSpeech.SUCCESS) {
                            ttsReady = true
                            sharedTts?.language = Locale.getDefault()
                            sharedTts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "relay_tts")
                        }
                    }
                }
            }
            TypedValue.Text(text)
        }

        is ActionBlock.HttpRequest -> {
            val url = ExpressionResolver.resolve(block.urlExpr, ctx)
            RelayHttpClient.assertNotSelfWebhook(url)
            val bodyStr = ExpressionResolver.resolve(block.bodyExpr, ctx)
            val builder = Request.Builder().url(url)
            block.headers.forEach { (k, v) -> builder.addHeader(k, ExpressionResolver.resolve(v, ctx)) }
            val method = block.method.uppercase(Locale.US)
            if (method in listOf("POST", "PUT", "PATCH")) {
                builder.method(method, bodyStr.toRequestBody("application/json; charset=utf-8".toMediaType()))
            } else {
                builder.method(method, null)
            }
            httpClient.newCall(builder.build()).execute().use { resp ->
                val text = RelayHttpClient.readBoundedBody(resp)
                ctx.localVars["http_status"] = resp.code.toString()
                if (text.trimStart().startsWith("{") || text.trimStart().startsWith("[")) {
                    TypedValue.Json(text)
                } else {
                    TypedValue.Text(text)
                }
            }
        }

        is ActionBlock.JsonExtract -> {
            val raw = ExpressionResolver.resolve(block.inputExpr, ctx)
            val root = Json.parseToJsonElement(raw)
            var current: JsonElement = root
            for (segment in block.path.split(".").filter { it.isNotBlank() }) {
                current = when (current) {
                    is JsonObject -> current[segment] ?: JsonNull
                    is JsonArray -> segment.toIntOrNull()?.let { idx -> current.getOrNull(idx) } ?: JsonNull
                    else -> JsonNull
                }
            }
            val result = when (current) {
                is JsonPrimitive -> current.content
                is JsonNull -> ""
                else -> current.toString()
            }
            TypedValue.Text(result)
        }

        is ActionBlock.TextTransform -> {
            val input = ExpressionResolver.resolve(block.inputExpr, ctx)
            val a1 = ExpressionResolver.resolve(block.arg1, ctx)
            val a2 = ExpressionResolver.resolve(block.arg2, ctx)
            val out = when (block.operation.uppercase(Locale.US)) {
                "UPPER" -> input.uppercase(Locale.getDefault())
                "LOWER" -> input.lowercase(Locale.getDefault())
                "TRIM" -> input.trim()
                "REPLACE" -> input.replace(a1, a2)
                "REGEX_EXTRACT" -> Regex(a1).find(input)?.value.orEmpty()
                "URL_ENCODE" -> URLEncoder.encode(input, "UTF-8")
                "BASE64_ENCODE" -> Base64.encodeToString(input.toByteArray(), Base64.NO_WRAP)
                "BASE64_DECODE" -> String(Base64.decode(input, Base64.DEFAULT))
                else -> a1.ifBlank { input }
            }
            TypedValue.Text(out)
        }

        is ActionBlock.MathEval -> {
            val resolved = ExpressionResolver.resolve(block.expression, ctx)
            TypedValue.Number(ExpressionResolver.evalMath(resolved))
        }

        is ActionBlock.ClipboardAction -> {
            withContext(Dispatchers.Main) {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                if (block.write) {
                    val value = ExpressionResolver.resolve(block.textExpr, ctx)
                    cm.setPrimaryClip(ClipData.newPlainText("Relay", value))
                    TypedValue.Text(value)
                } else {
                    val clip = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                    TypedValue.Text(clip)
                }
            }
        }

        is ActionBlock.LaunchApp -> {
            val launchIntent = context.packageManager.getLaunchIntentForPackage(block.packageName)
                ?: throw IllegalStateException("App not found: ${block.packageName}")
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launchIntent)
            TypedValue.Text(block.packageName)
        }

        is ActionBlock.OpenUrl -> {
            val url = ExpressionResolver.resolve(block.urlExpr, ctx).trim()
            if (!isAllowedOpenUrlScheme(url)) {
                throw SecurityException("Blocked disallowed URL scheme in OpenUrl")
            }
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val resolved = intent.resolveActivity(context.packageManager)
            if (resolved?.packageName == context.packageName) {
                throw SecurityException("OpenUrl cannot resolve to Relay's own package")
            }
            context.startActivity(intent)
            TypedValue.Url(url)
        }

        is ActionBlock.SendIntent -> {
            if (block.packageName.equals(context.packageName, ignoreCase = true)) {
                throw SecurityException("SendIntent cannot target Relay's own package")
            }
            val intent = Intent(block.action).apply { selector = null }
            if (block.packageName.isNotBlank()) intent.setPackage(block.packageName)
            val uriStr = ExpressionResolver.resolve(block.dataUriExpr, ctx)
            if (uriStr.isNotBlank()) intent.data = Uri.parse(uriStr)
            block.extras.forEach { (k, v) -> intent.putExtra(k, ExpressionResolver.resolve(v, ctx)) }
            // Strip any URI permission grant flags for defense in depth
            intent.flags = intent.flags and (
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
            ).inv()
            if (block.broadcast) {
                val receivers = context.packageManager.queryBroadcastReceivers(intent, 0)
                if (receivers.any { it.activityInfo?.packageName == context.packageName }) {
                    throw SecurityException("SendIntent broadcast cannot resolve to Relay's own package")
                }
                context.sendBroadcast(intent)
            } else {
                val resolved = intent.resolveActivity(context.packageManager)
                if (resolved?.packageName == context.packageName) {
                    throw SecurityException("SendIntent activity cannot resolve to Relay's own package")
                }
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
            }
            TypedValue.Text(block.action)
        }

        is ActionBlock.ShowNotification -> {
            val title = ExpressionResolver.resolve(block.titleExpr, ctx)
            val body = ExpressionResolver.resolve(block.bodyExpr, ctx)
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channelId = "relay_workflow_alerts"
            nm.createNotificationChannel(
                NotificationChannel(channelId, "Workflow Notifications", NotificationManager.IMPORTANCE_DEFAULT)
            )
            val notif = NotificationCompat.Builder(context, channelId)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setAutoCancel(true)
                .build()
            nm.notify((System.currentTimeMillis() % 100000).toInt(), notif)
            TypedValue.Text(body)
        }

        is ActionBlock.ShowToast -> {
            val msg = ExpressionResolver.resolve(block.messageExpr, ctx)
            mainHandler.post { Toast.makeText(context, msg, Toast.LENGTH_SHORT).show() }
            TypedValue.Text(msg)
        }

        is ActionBlock.ShareOutput -> {
            val text = ExpressionResolver.resolve(block.textExpr, ctx)
            val fileVal = ctx.lastOutput as? TypedValue.FileUri
            val send = if (fileVal != null && text == fileVal.uri && fileVal.uri.startsWith("content://")) {
                Intent(Intent.ACTION_SEND).apply {
                    type = fileVal.mimeType.ifBlank { "*/*" }
                    putExtra(Intent.EXTRA_STREAM, Uri.parse(fileVal.uri))
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            } else {
                Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, text)
                }
            }
            val chooser = Intent.createChooser(send, "Share from Relay")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(chooser)
            TypedValue.Text(text)
        }

        // --- Phase 2: Accessibility, Notification Listener, Shizuku ---
        is ActionBlock.UiTap -> {
            val svc = RelayAccessibilityService.instance
                ?: throw IllegalStateException("Enable Relay Accessibility Service in Settings")
            val ok = if (block.matchText.isNotBlank()) {
                svc.clickByText(ExpressionResolver.resolve(block.matchText, ctx))
            } else {
                svc.performTap(block.x, block.y)
            }
            TypedValue.Bool(ok)
        }

        is ActionBlock.UiSwipe -> {
            val svc = RelayAccessibilityService.instance
                ?: throw IllegalStateException("Enable Relay Accessibility Service in Settings")
            TypedValue.Bool(svc.performSwipe(block.startX, block.startY, block.endX, block.endY, block.durationMs))
        }

        is ActionBlock.UiReadText -> {
            val svc = RelayAccessibilityService.instance
                ?: throw IllegalStateException("Enable Relay Accessibility Service in Settings")
            TypedValue.Text(svc.readVisibleScreenText())
        }

        is ActionBlock.UiGlobalAction -> {
            val svc = RelayAccessibilityService.instance
                ?: throw IllegalStateException("Enable Relay Accessibility Service in Settings")
            TypedValue.Bool(svc.performNamedGlobalAction(block.action))
        }

        is ActionBlock.NotificationAction -> {
            val listener = RelayNotificationListener.instance
                ?: throw IllegalStateException("Enable Relay Notification Access in Settings")
            val reply = ExpressionResolver.resolve(block.replyTextExpr, ctx)
            val count = if (reply.isNotBlank()) {
                listener.replyToMatching(block.packageFilter, reply)
            } else {
                listener.dismissMatching(block.packageFilter)
            }
            TypedValue.Number(count.toDouble())
        }

        is ActionBlock.ShizukuShell -> {
            val cmd = ExpressionResolver.resolve(block.commandExpr, ctx)
            TypedValue.Text(ShizukuBackend.runShell(cmd))
        }

        is ActionBlock.ShizukuToggleRadio -> {
            TypedValue.Text(ShizukuBackend.toggleRadio(block.target, block.enable))
        }

        // --- Phase 3: Tasker Plugin, Pure-Kotlin Expression, Overlay Scene, Root ---
        is ActionBlock.TaskerPlugin -> {
            val resolvedExtras = block.extras.mapValues { ExpressionResolver.resolve(it.value, ctx) }
            val res = TaskerPluginHost.fireSettingAndAwait(context, block.pluginPackage, block.pluginClass, resolvedExtras)
            res.returnedVars.forEach { (k, v) -> ctx.localVars[k] = v }
            val out = res.resultData.ifBlank {
                if (res.returnedVars.isNotEmpty()) res.returnedVars.entries.joinToString("\n") { "${it.key}=${it.value}" }
                else "Fired ${block.blurb}"
            }
            TypedValue.Text(out)
        }

        is ActionBlock.EvalExpression -> {
            val out = KotlinExpressionEngine.evaluate(block.expression, ctx)
            TypedValue.Text(out)
        }

        is ActionBlock.ShowOverlayScene -> {
            val title = ExpressionResolver.resolve(block.titleExpr, ctx)
            val body = ExpressionResolver.resolve(block.bodyExpr, ctx)
            OverlaySceneService.show(context, title, body, block.buttonLabel, block.buttonWorkflowId)
            TypedValue.Text(title)
        }

        is ActionBlock.RootShell -> {
            val cmd = ExpressionResolver.resolve(block.commandExpr, ctx)
            TypedValue.Text(RootBackend.runSu(cmd))
        }

        // --- Phase 4: AI Prompt, Termux Command, Desktop Bridge ---
        is ActionBlock.AiPrompt -> {
            val prompt = ExpressionResolver.resolve(block.promptExpr, ctx)
            val sysPrompt = ExpressionResolver.resolve(block.systemPrompt, ctx)
            val keyName = block.apiKeyVar.trim().removePrefix("%")
            val apiKey = ctx.localVars[keyName] ?: ctx.globalVars[keyName]
                ?: ExpressionResolver.resolve(block.apiKeyVar, ctx)
            val mediaType = "application/json; charset=utf-8".toMediaType()
            if (block.provider.equals("GEMINI", ignoreCase = true)) {
                if (apiKey.isBlank()) {
                    throw IllegalStateException("Set global variable %$keyName with your Gemini API key in Settings")
                }
                val url = block.endpointUrl.ifBlank {
                    "https://generativelanguage.googleapis.com/v1beta/models/${block.model}:generateContent?key=$apiKey"
                }
                val payload = buildJsonObject {
                    if (sysPrompt.isNotBlank()) {
                        put("system_instruction", buildJsonObject {
                            put("parts", buildJsonArray { add(buildJsonObject { put("text", sysPrompt) }) })
                        })
                    }
                    put("contents", buildJsonArray {
                        add(buildJsonObject {
                            put("parts", buildJsonArray { add(buildJsonObject { put("text", prompt) }) })
                        })
                    })
                }.toString()
                val req = Request.Builder().url(url).post(payload.toRequestBody(mediaType)).build()
                httpClient.newCall(req).execute().use { resp ->
                    val raw = RelayHttpClient.readBoundedBody(resp)
                    ctx.localVars["http_status"] = resp.code.toString()
                    if (!resp.isSuccessful) throw IllegalStateException("Gemini HTTP ${resp.code}: ${raw.take(200)}")
                    val parsed = Json.parseToJsonElement(raw).jsonObject
                    val text = parsed["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
                        ?.get("content")?.jsonObject
                        ?.get("parts")?.jsonArray?.firstOrNull()?.jsonObject
                        ?.get("text")?.jsonPrimitive?.contentOrNull
                        ?: raw
                    TypedValue.Text(text)
                }
            } else {
                val url = block.endpointUrl.ifBlank { "https://api.openai.com/v1/chat/completions" }
                val payload = buildJsonObject {
                    put("model", block.model)
                    put("messages", buildJsonArray {
                        if (sysPrompt.isNotBlank()) {
                            add(buildJsonObject { put("role", "system"); put("content", sysPrompt) })
                        }
                        add(buildJsonObject { put("role", "user"); put("content", prompt) })
                    })
                }.toString()
                val reqBuilder = Request.Builder().url(url).post(payload.toRequestBody(mediaType))
                if (apiKey.isNotBlank()) reqBuilder.addHeader("Authorization", "Bearer $apiKey")
                httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                    val raw = RelayHttpClient.readBoundedBody(resp)
                    ctx.localVars["http_status"] = resp.code.toString()
                    if (!resp.isSuccessful) throw IllegalStateException("AI HTTP ${resp.code}: ${raw.take(200)}")
                    val parsed = Json.parseToJsonElement(raw).jsonObject
                    val text = parsed["choices"]?.jsonArray?.firstOrNull()?.jsonObject
                        ?.get("message")?.jsonObject
                        ?.get("content")?.jsonPrimitive?.contentOrNull
                        ?: raw
                    TypedValue.Text(text)
                }
            }
        }

        is ActionBlock.TermuxCommand -> {
            val resolvedArgs = ExpressionResolver.resolve(block.argumentsExpr, ctx)
            val resolvedWorkdir = ExpressionResolver.resolve(block.workingDir, ctx)
            val argArray = parseShellArgs(resolvedArgs)
            val res = TermuxBridge.runCommand(
                context = context,
                executablePath = block.executablePath,
                args = argArray,
                workingDir = resolvedWorkdir,
                background = block.background,
                waitForResult = block.waitForResult
            )
            ctx.localVars["termux_stdout"] = res.stdout
            ctx.localVars["termux_stderr"] = res.stderr
            ctx.localVars["termux_exit_code"] = res.exitCode.toString()
            val combined = res.stdout.ifBlank { res.stderr.ifBlank { res.errMsg.ifBlank { "Exit ${res.exitCode}" } } }
            TypedValue.Text(combined.trimEnd())
        }

        is ActionBlock.DesktopBridge -> {
            val url = ExpressionResolver.resolve(block.baseUrlExpr, ctx)
            val payload = ExpressionResolver.resolve(block.payloadExpr, ctx)
            val tokenKey = block.tokenVar.trim().removePrefix("%")
            val token = ctx.localVars[tokenKey] ?: ctx.globalVars[tokenKey] ?: ""
            val bodyJson = buildJsonObject {
                put("action", block.actionName)
                put("payload", payload)
                put("timestampMs", System.currentTimeMillis())
            }.toString()
            val reqBuilder = Request.Builder()
                .url(url)
                .post(bodyJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
            if (token.isNotBlank()) reqBuilder.addHeader("Authorization", "Bearer $token")
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                val raw = RelayHttpClient.readBoundedBody(resp)
                ctx.localVars["http_status"] = resp.code.toString()
                if (!resp.isSuccessful) throw IllegalStateException("Desktop Bridge HTTP ${resp.code}: ${raw.take(200)}")
                TypedValue.Text(raw.ifBlank { "OK (${resp.code})" })
            }
        }

        // --- Shortcuts Parity: Collections, Quick Look, Media/Files, PIM/Device ---
        is ActionBlock.ListOperation -> {
            val raw = ExpressionResolver.resolve(block.inputExpr, ctx)
            val delim = block.arg.replace("\\n", "\n").ifEmpty { "\n" }
            val items: List<String> = if (block.inputExpr.trim() == "@prev" && ctx.lastOutput is TypedValue.ListVal) {
                (ctx.lastOutput as TypedValue.ListVal).items
            } else {
                val trimmed = raw.trim()
                if (trimmed.startsWith("[")) {
                    runCatching {
                        Json.parseToJsonElement(trimmed).jsonArray.map { el ->
                            if (el is JsonPrimitive) el.content else el.toString()
                        }
                    }.getOrElse { raw.split(delim).filter { it.isNotEmpty() } }
                } else {
                    raw.split(delim).filter { it.isNotEmpty() }
                }
            }
            when (block.operation.uppercase(Locale.US)) {
                "SPLIT" -> TypedValue.ListVal(raw.split(delim).map { it.trim() }.filter { it.isNotEmpty() })
                "JOIN" -> TypedValue.Text(items.joinToString(delim))
                "FILTER_CONTAINS" -> TypedValue.ListVal(items.filter { it.contains(block.arg, ignoreCase = true) })
                "SORT_ASC" -> TypedValue.ListVal(items.sorted())
                "SORT_DESC" -> TypedValue.ListVal(items.sortedDescending())
                "UNIQUE" -> TypedValue.ListVal(items.distinct())
                "REVERSE" -> TypedValue.ListVal(items.reversed())
                "FIRST" -> TypedValue.Text(items.firstOrNull().orEmpty())
                "LAST" -> TypedValue.Text(items.lastOrNull().orEmpty())
                "COUNT" -> TypedValue.Number(items.size.toDouble())
                else -> TypedValue.ListVal(items)
            }
        }

        is ActionBlock.DictionaryOperation -> {
            val raw = ExpressionResolver.resolve(block.inputExpr, ctx).trim()
            val key = ExpressionResolver.resolve(block.keyExpr, ctx)
            val value = ExpressionResolver.resolve(block.valueExpr, ctx)
            val map = mutableMapOf<String, JsonElement>()
            if (raw.startsWith("{")) {
                runCatching {
                    Json.parseToJsonElement(raw).jsonObject.forEach { (k, v) -> map[k] = v }
                }
            }
            when (block.operation.uppercase(Locale.US)) {
                "CREATE" -> {
                    val fresh = mutableMapOf<String, JsonElement>()
                    if (key.isNotBlank()) fresh[key] = JsonPrimitive(value)
                    TypedValue.Json(JsonObject(fresh).toString())
                }
                "SET" -> {
                    map[key] = JsonPrimitive(value)
                    TypedValue.Json(JsonObject(map).toString())
                }
                "GET" -> {
                    val el = map[key]
                    val out = when (el) {
                        is JsonPrimitive -> el.content
                        null, is JsonNull -> ""
                        else -> el.toString()
                    }
                    TypedValue.Text(out)
                }
                "DELETE" -> {
                    map.remove(key)
                    TypedValue.Json(JsonObject(map).toString())
                }
                "KEYS" -> TypedValue.ListVal(map.keys.toList())
                "VALUES" -> TypedValue.ListVal(map.values.map { if (it is JsonPrimitive) it.content else it.toString() })
                else -> TypedValue.Json(JsonObject(map).toString())
            }
        }

        is ActionBlock.QuickLook -> {
            val title = ExpressionResolver.resolve(block.titleExpr, ctx).ifBlank { "Quick Look" }
            val content = ExpressionResolver.resolve(block.contentExpr, ctx)
            promptBus.showQuickLook(title, content)
            TypedValue.Text(content)
        }

        is ActionBlock.FileOperation -> MediaFileExecutors.executeFileOperation(context, block, ctx)
        is ActionBlock.ImageTransform -> MediaFileExecutors.executeImageTransform(context, block, ctx)
        is ActionBlock.MakePdf -> MediaFileExecutors.executeMakePdf(context, block, ctx)
        is ActionBlock.OcrExtractText -> MediaFileExecutors.executeOcr(context, block, ctx)
        is ActionBlock.DateMath -> PimDeviceExecutors.executeDateMath(block, ctx)
        is ActionBlock.CalendarAction -> PimDeviceExecutors.executeCalendarAction(context, block, ctx)
        is ActionBlock.ContactsAction -> PimDeviceExecutors.executeContactsAction(context, block, ctx)
        is ActionBlock.AlarmTimerAction -> PimDeviceExecutors.executeAlarmTimer(context, block, ctx)
        is ActionBlock.GetLocation -> PimDeviceExecutors.executeGetLocation(context, block, ctx)
        is ActionBlock.GetDeviceDetails -> PimDeviceExecutors.executeGetDeviceDetails(context, block)

        is ActionBlock.RunTaskerTask -> {
            val taskName = ExpressionResolver.resolve(block.taskName, ctx).trim()
            if (taskName.isBlank()) throw IllegalArgumentException("Tasker task name is empty")
            val p1 = ExpressionResolver.resolve(block.par1Expr, ctx)
            val p2 = ExpressionResolver.resolve(block.par2Expr, ctx)
            val intent = Intent("net.dinglisch.android.tasker.ACTION_TASK").apply {
                setPackage("net.dinglisch.android.taskerm")
                putExtra("version_number", "1.0")
                putExtra("task_name", taskName)
                val varNames = arrayListOf<String>()
                val varValues = arrayListOf<String>()
                if (p1.isNotBlank()) { varNames.add("%par1"); varValues.add(p1) }
                if (p2.isNotBlank()) { varNames.add("%par2"); varValues.add(p2) }
                if (varNames.isNotEmpty()) {
                    putStringArrayListExtra("varNames", varNames)
                    putStringArrayListExtra("varValues", varValues)
                }
            }
            context.sendBroadcast(intent)
            TypedValue.Text("Dispatched Tasker task: $taskName")
        }

        is ActionBlock.MacroDroidTrigger -> {
            val target = ExpressionResolver.resolve(block.targetExpr, ctx).trim()
            val payload = ExpressionResolver.resolve(block.payloadExpr, ctx)
            if (block.mode.equals("WEBHOOK", ignoreCase = true)) {
                val sep = if ("?" in target) "&" else "?"
                val finalUrl = if (payload.isNotBlank()) {
                    "$target${sep}payload=${java.net.URLEncoder.encode(payload, "UTF-8")}"
                } else target
                RelayHttpClient.assertNotSelfWebhook(finalUrl)
                val req = Request.Builder().url(finalUrl).get().build()
                httpClient.newCall(req).execute().use { resp ->
                    val body = RelayHttpClient.readBoundedBody(resp)
                    if (!resp.isSuccessful) throw IllegalStateException("MacroDroid webhook HTTP ${resp.code}")
                    TypedValue.Text(body.ifBlank { "MacroDroid webhook OK (${resp.code})" })
                }
            } else {
                val intent = Intent(target.ifBlank { "com.relay.automation.MACRODROID_TRIGGER" }).apply {
                    setPackage("com.arlosoft.macrodroid")
                    putExtra("payload", payload)
                    putExtra("input", payload)
                }
                context.sendBroadcast(intent)
                TypedValue.Text("Sent MacroDroid intent: $target")
            }
        }

        is ActionBlock.IfBranch, is ActionBlock.RepeatCount, is ActionBlock.RepeatEach,
        is ActionBlock.RunWorkflow, is ActionBlock.WaitDelay, is ActionBlock.StopWorkflow -> TypedValue.Empty
    }

    private fun parseShellArgs(raw: String): Array<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var inQuotes = false
        var quoteChar = '"'
        for (ch in raw) {
            when {
                inQuotes -> {
                    if (ch == quoteChar) inQuotes = false else cur.append(ch)
                }
                ch == '"' || ch == '\'' -> {
                    inQuotes = true
                    quoteChar = ch
                }
                ch.isWhitespace() -> {
                    if (cur.isNotEmpty()) {
                        out.add(cur.toString())
                        cur.clear()
                    }
                }
                else -> cur.append(ch)
            }
        }
        if (cur.isNotEmpty()) out.add(cur.toString())
        return out.toTypedArray()
    }

    companion object {
        private val ALLOWED_URL_SCHEMES = setOf("http", "https", "mailto", "geo")

        internal fun isAllowedOpenUrlScheme(rawUrl: String): Boolean {
            val scheme = runCatching { URI(rawUrl.trim()).scheme?.lowercase(Locale.US) }.getOrNull()
                ?: return false
            return scheme in ALLOWED_URL_SCHEMES
        }
    }
}
