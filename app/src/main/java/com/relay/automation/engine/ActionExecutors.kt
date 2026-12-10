package com.relay.automation.engine

import android.app.AutomaticZenRule
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.UiModeManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.MediaStore
import android.provider.Settings
import android.service.notification.Condition
import android.service.notification.ZenDeviceEffects
import android.speech.tts.TextToSpeech
import android.util.Base64
import android.view.KeyEvent
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.relay.automation.R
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
                .setSmallIcon(R.drawable.ic_stat_relay)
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

        // --- v2.3.0: Essentials Parity First-Class Actions ---
        is ActionBlock.SetPowerSaving -> {
            val v = if (block.enabled) "1" else "0"
            val okDirect = runCatching {
                Settings.Global.putInt(context.contentResolver, "low_power", if (block.enabled) 1 else 0)
            }.getOrDefault(false)
            if (!okDirect) {
                ShizukuBackend.runPrivilegedShell("settings put global low_power $v")
            }
            TypedValue.Bool(block.enabled)
        }

        is ActionBlock.SetDarkTheme -> {
            val uiMode = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
            val currentlyDark = uiMode?.nightMode == UiModeManager.MODE_NIGHT_YES
            val nextDark = when (block.mode.uppercase(Locale.US)) {
                "ON" -> true
                "OFF" -> false
                else -> !currentlyDark
            }
            val arg = if (nextDark) "yes" else "no"
            ShizukuBackend.runPrivilegedShell("cmd uimode night $arg")
            TypedValue.Bool(nextDark)
        }

        is ActionBlock.SetAutoBrightness -> {
            if (!Settings.System.canWrite(context)) {
                throw SecurityException("Grant Modify System Settings permission")
            }
            val currentMode = Settings.System.getInt(
                context.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
            val nextAuto = when (block.mode.uppercase(Locale.US)) {
                "ON" -> true
                "OFF" -> false
                else -> currentMode != Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
            }
            Settings.System.putInt(
                context.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                if (nextAuto) Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC else Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
            TypedValue.Bool(nextAuto)
        }

        is ActionBlock.SetCaffeinate -> {
            synchronized(caffeinateLock) {
                caffeinateWakeLock?.let { wl ->
                    if (wl.isHeld) runCatching { wl.release() }
                }
                caffeinateWakeLock = null
                if (block.enabled) {
                    val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
                    val mins = block.durationMinutes.coerceIn(1, 240)
                    @Suppress("DEPRECATION")
                    val wl = pm.newWakeLock(
                        PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                        "Relay:Caffeinate"
                    )
                    wl.acquire(mins * 60_000L)
                    caffeinateWakeLock = wl
                    TypedValue.Text("Screen awake for ${mins}m")
                } else {
                    TypedValue.Text("Caffeinate stopped")
                }
            }
        }

        is ActionBlock.SetDeviceEffects -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                if (nm.isNotificationPolicyAccessGranted) {
                    val effects = ZenDeviceEffects.Builder()
                        .setShouldDisplayGrayscale(block.enabled && block.grayscale)
                        .setShouldSuppressAmbientDisplay(block.enabled && block.suppressAmbient)
                        .setShouldDimWallpaper(block.enabled && block.dimWallpaper)
                        .setShouldUseNightMode(block.enabled && block.nightMode)
                        .build()
                    val condId = Uri.parse("condition://com.relay.automation/device_effects")
                    val existingId = nm.automaticZenRules.entries
                        .firstOrNull { it.value.conditionId == condId }?.key
                    val rule = AutomaticZenRule.Builder("Relay Display Effects", condId)
                        .setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
                        .setDeviceEffects(effects)
                        .setEnabled(block.enabled)
                        .build()
                    val ruleId = if (existingId != null) {
                        nm.updateAutomaticZenRule(existingId, rule)
                        existingId
                    } else {
                        nm.addAutomaticZenRule(rule)
                    }
                    if (ruleId != null) {
                        val state = if (block.enabled) Condition.STATE_TRUE else Condition.STATE_FALSE
                        nm.setAutomaticZenRuleState(ruleId, Condition(condId, "Relay Display Effects", state))
                    }
                    TypedValue.Bool(block.enabled)
                } else {
                    throw SecurityException("Grant Do Not Disturb Access in Settings for Display Effects")
                }
            } else {
                // Fallback on Android 10–14 via Shizuku grayscale/dark mode
                val grayVal = if (block.enabled && block.grayscale) "1" else "0"
                ShizukuBackend.runPrivilegedShell(
                    "settings put secure accessibility_display_daltonizer_enabled $grayVal && " +
                        "settings put secure accessibility_display_daltonizer 0"
                )
                TypedValue.Bool(block.enabled)
            }
        }

        is ActionBlock.SetChargingMode -> {
            val mode = block.mode.uppercase(Locale.US)
            val cmd = when (mode) {
                "OFF" -> "settings put secure adaptive_charging_enabled 0 && settings put secure charge_optimization_mode 0"
                "LIMITED" -> "settings put secure adaptive_charging_enabled 1 && settings put secure charge_optimization_mode 2"
                else -> "settings put secure adaptive_charging_enabled 1 && settings put secure charge_optimization_mode 1"
            }
            ShizukuBackend.runPrivilegedShell(cmd)
            TypedValue.Text(mode)
        }

        is ActionBlock.SetCustomSetting -> {
            val table = block.table.uppercase(Locale.US)
            require(table in setOf("SYSTEM", "SECURE", "GLOBAL")) { "Invalid settings table: $table" }
            val key = block.key.trim()
            require(isValidSettingKey(key)) { "Invalid setting key: $key" }
            val value = ExpressionResolver.resolve(block.valueExpr, ctx).trim()
            require(isValidSettingValue(value)) { "Disallowed characters in setting value" }
            val okDirect = runCatching {
                when (table) {
                    "SYSTEM" -> Settings.System.putString(context.contentResolver, key, value)
                    "SECURE" -> Settings.Secure.putString(context.contentResolver, key, value)
                    else -> Settings.Global.putString(context.contentResolver, key, value)
                }
            }.getOrDefault(false)
            if (!okDirect) {
                ShizukuBackend.runPrivilegedShell("settings put ${table.lowercase(Locale.US)} $key '$value'")
            }
            TypedValue.Text("$table/$key=$value")
        }

        is ActionBlock.FreezeApps -> {
            val raw = ExpressionResolver.resolve(block.packagesExpr, ctx)
            val pkgs = raw.split(",", "\n", " ").map { it.trim() }.filter { it.isNotEmpty() }
            if (pkgs.isEmpty()) throw IllegalArgumentException("Specify at least one package name")
            val unfreeze = block.mode.equals("UNFREEZE", ignoreCase = true)
            for (pkg in pkgs) {
                require(isValidPackageName(pkg)) { "Invalid package name: $pkg" }
                if (pkg.equals(context.packageName, ignoreCase = true)) {
                    throw SecurityException("Cannot freeze Relay itself")
                }
                val cmd = if (unfreeze) "pm enable $pkg" else "pm disable-user --user 0 $pkg"
                ShizukuBackend.runPrivilegedShell(cmd)
            }
            TypedValue.Text("${if (unfreeze) "Unfroze" else "Froze"} ${pkgs.size} app(s)")
        }

        is ActionBlock.SetKeyboard -> {
            val imeId = ExpressionResolver.resolve(block.imeIdExpr, ctx).trim()
            require(isValidImeId(imeId)) { "Invalid keyboard IME ID: $imeId" }
            val okDirect = runCatching {
                Settings.Secure.putString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD, imeId)
            }.getOrDefault(false)
            if (!okDirect) {
                ShizukuBackend.runPrivilegedShell("ime set '$imeId'")
            }
            TypedValue.Text(imeId)
        }

        is ActionBlock.LaunchActivity -> {
            val pkg = block.packageName.trim()
            val cls = block.className.trim()
            require(isValidPackageName(pkg)) { "Invalid package name: $pkg" }
            require(isValidClassName(cls)) { "Invalid class name: $cls" }
            if (pkg.equals(context.packageName, ignoreCase = true)) {
                throw SecurityException("LaunchActivity cannot target Relay's own package")
            }
            val fullCls = if (cls.startsWith(".")) "$pkg$cls" else cls
            if (block.useRoot) {
                ShizukuBackend.runPrivilegedShell("am start -n $pkg/$fullCls", preferRoot = true)
            } else {
                val intent = Intent().apply {
                    component = ComponentName(pkg, fullCls)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            }
            TypedValue.Text("$pkg/$fullCls")
        }

        is ActionBlock.SystemQuickAction -> {
            val act = block.action.uppercase(Locale.US)
            when (act) {
                "SCREEN_OFF" -> {
                    val svc = RelayAccessibilityService.instance
                    if (svc != null) svc.performNamedGlobalAction("LOCK_SCREEN")
                    else ShizukuBackend.runPrivilegedShell("input keyevent 223")
                }
                "TAKE_SCREENSHOT" -> {
                    val svc = RelayAccessibilityService.instance
                        ?: throw IllegalStateException("Enable Relay Accessibility Service in Settings")
                    svc.performNamedGlobalAction("SCREENSHOT")
                }
                "SPLIT_SCREEN" -> {
                    val svc = RelayAccessibilityService.instance
                        ?: throw IllegalStateException("Enable Relay Accessibility Service in Settings")
                    svc.performNamedGlobalAction("SPLIT_SCREEN")
                }
                "OPEN_CAMERA" -> {
                    context.startActivity(
                        Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
                "OPEN_VIDEO_CAMERA" -> {
                    context.startActivity(
                        Intent(MediaStore.INTENT_ACTION_VIDEO_CAMERA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
                "OPEN_QR_SCANNER" -> {
                    val qrIntent = Intent("com.android.systemui.action.LAUNCH_QR_CODE_SCANNER")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { context.startActivity(qrIntent) }.onFailure {
                        context.startActivity(
                            Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                }
                "OPEN_NOW_PLAYING" -> {
                    val np = Intent("com.google.intelligence.sense.NOW_PLAYING_HISTORY")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { context.startActivity(np) }.onFailure {
                        ShizukuBackend.runPrivilegedShell("am start -a com.google.intelligence.sense.NOW_PLAYING_HISTORY")
                    }
                }
                "LIKE_CURRENT_SONG" -> {
                    val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                    am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_THUMBS_UP))
                    am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_THUMBS_UP))
                }
                "PIN_APP" -> {
                    ShizukuBackend.runPrivilegedShell("am task lock top")
                }
                "CIRCLE_TO_SEARCH" -> {
                    ShizukuBackend.runPrivilegedShell("cmd activity broadcast -a com.google.android.googlequicksearchbox.MUSIC_SEARCH || input keyevent --longpress KEYCODE_HOME")
                }
                else -> throw IllegalArgumentException("Unknown quick action: $act")
            }
            TypedValue.Text(act)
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
        private val SETTING_KEY_REGEX = Regex("^[a-zA-Z0-9_.-]{1,128}$")
        private val SETTING_VALUE_REGEX = Regex("^[a-zA-Z0-9_.:/@,+\\- ]{0,256}$")
        private val PACKAGE_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)+$")
        private val CLASS_REGEX = Regex("^[a-zA-Z0-9_.$]{1,200}$")
        private val IME_ID_REGEX = Regex("^[a-zA-Z0-9_.]+/[a-zA-Z0-9_.$]+$")

        private val caffeinateLock = Any()
        @Volatile
        private var caffeinateWakeLock: PowerManager.WakeLock? = null

        internal fun isAllowedOpenUrlScheme(rawUrl: String): Boolean {
            val scheme = runCatching { URI(rawUrl.trim()).scheme?.lowercase(Locale.US) }.getOrNull()
                ?: return false
            return scheme in ALLOWED_URL_SCHEMES
        }

        internal fun isValidSettingKey(key: String): Boolean = SETTING_KEY_REGEX.matches(key)
        internal fun isValidSettingValue(value: String): Boolean = SETTING_VALUE_REGEX.matches(value)
        internal fun isValidPackageName(pkg: String): Boolean = PACKAGE_REGEX.matches(pkg)
        internal fun isValidClassName(cls: String): Boolean = CLASS_REGEX.matches(cls)
        internal fun isValidImeId(imeId: String): Boolean = IME_ID_REGEX.matches(imeId)
    }
}
