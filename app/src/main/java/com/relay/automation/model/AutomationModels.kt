package com.relay.automation.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
enum class WorkflowKind {
    RULE,       // Pixel Rules style (context-driven)
    SHORTCUT,   // Apple Shortcuts style (tap / Share Sheet / QS Tile)
    MACRO       // Tasker / MacroDroid power profile (Enter + Exit + Constraints)
}

@Serializable
enum class ConstraintMode { ALL, ANY }

@Serializable
sealed class TypedValue {
    @Serializable @SerialName("empty") data object Empty : TypedValue()
    @Serializable @SerialName("text") data class Text(val value: String) : TypedValue()
    @Serializable @SerialName("number") data class Number(val value: Double) : TypedValue()
    @Serializable @SerialName("bool") data class Bool(val value: Boolean) : TypedValue()
    @Serializable @SerialName("url") data class Url(val value: String) : TypedValue()
    @Serializable @SerialName("json") data class Json(val raw: String) : TypedValue()
    @Serializable @SerialName("list") data class ListVal(val items: List<String>) : TypedValue()
    @Serializable @SerialName("file") data class FileUri(val uri: String, val mimeType: String = "*/*") : TypedValue()

    fun asString(): String = when (this) {
        Empty -> ""
        is Text -> value
        is Number -> if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()
        is Bool -> value.toString()
        is Url -> value
        is Json -> raw
        is ListVal -> items.joinToString("\n")
        is FileUri -> uri
    }

    fun asBoolean(): Boolean = when (this) {
        Empty -> false
        is Bool -> value
        is Number -> value != 0.0
        is Text -> value.isNotBlank() && !value.equals("false", ignoreCase = true) && value != "0"
        is ListVal -> items.isNotEmpty()
        else -> asString().isNotBlank()
    }
}

@Serializable
sealed class TriggerSpec {
    abstract val id: String
    abstract val summary: String

    // --- Phase 1: Standard Android APIs ---
    @Serializable @SerialName("wifi")
    data class WifiState(
        override val id: String = UUID.randomUUID().toString(),
        val ssidFilter: String = "", // empty = any Wi-Fi
        val onConnect: Boolean = true
    ) : TriggerSpec() {
        override val summary get() = "Wi-Fi ${if (onConnect) "Connected" else "Disconnected"}${if (ssidFilter.isNotBlank()) " ($ssidFilter)" else ""}"
    }

    @Serializable @SerialName("bluetooth")
    data class BluetoothDevice(
        override val id: String = UUID.randomUUID().toString(),
        val deviceNameFilter: String = "",
        val onConnect: Boolean = true
    ) : TriggerSpec() {
        override val summary get() = "Bluetooth ${if (onConnect) "Connected" else "Disconnected"}${if (deviceNameFilter.isNotBlank()) " ($deviceNameFilter)" else ""}"
    }

    @Serializable @SerialName("charging")
    data class ChargingState(
        override val id: String = UUID.randomUUID().toString(),
        val pluggedIn: Boolean = true
    ) : TriggerSpec() {
        override val summary get() = if (pluggedIn) "Charger Connected" else "Charger Unplugged"
    }

    @Serializable @SerialName("battery")
    data class BatteryLevel(
        override val id: String = UUID.randomUUID().toString(),
        val thresholdPercent: Int = 20,
        val below: Boolean = true,
        val cooldownSeconds: Int = 60,
        val hysteresisPercent: Int = 2
    ) : TriggerSpec() {
        override val summary get() = "Battery ${if (below) "≤" else "≥"} $thresholdPercent% (±${hysteresisPercent}%)"
    }

    @Serializable @SerialName("time")
    data class TimeSchedule(
        override val id: String = UUID.randomUUID().toString(),
        val hour: Int = 22,
        val minute: Int = 0,
        val daysOfWeek: List<Int> = listOf(1, 2, 3, 4, 5, 6, 7)
    ) : TriggerSpec() {
        override val summary get() = "Daily at %02d:%02d".format(hour, minute)
    }

    @Serializable @SerialName("geofence")
    data class Geofence(
        override val id: String = UUID.randomUUID().toString(),
        val label: String = "Home",
        val latitude: Double = 28.4089,
        val longitude: Double = 77.3178,
        val radiusMeters: Float = 150f,
        val onEnter: Boolean = true
    ) : TriggerSpec() {
        override val summary get() = "${if (onEnter) "Enter" else "Exit"} $label (${radiusMeters.toInt()}m)"
    }

    @Serializable @SerialName("boot")
    data class BootCompleted(override val id: String = UUID.randomUUID().toString()) : TriggerSpec() {
        override val summary get() = "Device Boot Completed"
    }

    @Serializable @SerialName("share_sheet")
    data class ShareSheet(
        override val id: String = UUID.randomUUID().toString(),
        val mimeFilter: String = "*/*"
    ) : TriggerSpec() {
        override val summary get() = "Share Sheet ($mimeFilter)"
    }

    @Serializable @SerialName("manual")
    data class Manual(override val id: String = UUID.randomUUID().toString()) : TriggerSpec() {
        override val summary get() = "Manual / Widget / QS Tile"
    }

    @Serializable @SerialName("quick_tile")
    data class QuickTile(
        override val id: String = UUID.randomUUID().toString(),
        val tileSlot: Int = 1
    ) : TriggerSpec() {
        override val summary get() = "Quick Settings Tile #$tileSlot"
    }

    @Serializable @SerialName("deep_link")
    data class DeepLink(
        override val id: String = UUID.randomUUID().toString(),
        val slug: String = "run"
    ) : TriggerSpec() {
        override val summary get() = "Deep Link (relay://run?id=$slug)"
    }

    @Serializable @SerialName("webhook")
    data class Webhook(
        override val id: String = UUID.randomUUID().toString(),
        val slug: String = "hook"
    ) : TriggerSpec() {
        override val summary get() = "HTTP Webhook (:8765/run/$slug)"
    }

    @Serializable @SerialName("nfc_tag")
    data class NfcTag(
        override val id: String = UUID.randomUUID().toString(),
        val tagId: String = ""
    ) : TriggerSpec() {
        override val summary get() = "NFC Tag${if (tagId.isNotBlank()) " ($tagId)" else " (Any)"}"
    }

    // --- Phase 2: Accessibility & Notification Listener ---
    @Serializable @SerialName("app_launched")
    data class AppLaunched(
        override val id: String = UUID.randomUUID().toString(),
        val packageName: String = ""
    ) : TriggerSpec() {
        override val summary get() = "App Opened (${packageName.ifBlank { "Any" }})"
    }

    @Serializable @SerialName("notification_received")
    data class NotificationReceived(
        override val id: String = UUID.randomUUID().toString(),
        val packageFilter: String = "",
        val textContains: String = ""
    ) : TriggerSpec() {
        override val summary get() = "Notification${if (packageFilter.isNotBlank()) " from $packageFilter" else ""}${if (textContains.isNotBlank()) " matching '$textContains'" else ""}"
    }

    // --- Phase 3: Broadcast Intent & Screen Events ---
    @Serializable @SerialName("screen_event")
    data class ScreenEvent(
        override val id: String = UUID.randomUUID().toString(),
        val event: String = "SCREEN_ON" // SCREEN_ON, SCREEN_OFF, USER_PRESENT
    ) : TriggerSpec() {
        override val summary get() = when (event.uppercase()) {
            "SCREEN_OFF" -> "Screen Turned Off"
            "USER_PRESENT" -> "Device Unlocked"
            else -> "Screen Turned On"
        }
    }

    @Serializable @SerialName("intent_received")
    data class IntentReceived(
        override val id: String = UUID.randomUUID().toString(),
        val actionName: String = "com.relay.automation.CUSTOM"
    ) : TriggerSpec() {
        override val summary get() = "Intent: $actionName"
    }

    // --- v2.3.0: Essentials Parity Triggers ---
    @Serializable @SerialName("power_saving")
    data class PowerSavingState(
        override val id: String = UUID.randomUUID().toString(),
        val enabled: Boolean = true
    ) : TriggerSpec() {
        override val summary get() = if (enabled) "Battery Saver turned on" else "Battery Saver turned off"
    }

    @Serializable @SerialName("dnd_state")
    data class DndState(
        override val id: String = UUID.randomUUID().toString(),
        val enabled: Boolean = true
    ) : TriggerSpec() {
        override val summary get() = if (enabled) "Do Not Disturb turned on" else "Do Not Disturb turned off"
    }

    @Serializable @SerialName("android_auto")
    data class AndroidAutoState(
        override val id: String = UUID.randomUUID().toString(),
        val connected: Boolean = true
    ) : TriggerSpec() {
        override val summary get() = if (connected) "Android Auto connected" else "Android Auto disconnected"
    }

    @Serializable @SerialName("app_closed")
    data class AppClosed(
        override val id: String = UUID.randomUUID().toString(),
        val packageName: String = ""
    ) : TriggerSpec() {
        override val summary get() = "App closed (${packageName.ifBlank { "Any" }})"
    }

    // --- v2.5.0: Unified 4G/5G Boost & Stall-Healer State Machine ---
    @Serializable @SerialName("smart_5g_boost")
    data class Smart5gBoost(
        override val id: String = UUID.randomUUID().toString(),
        val mode: String = "SMART_BOOST",
        val boostThresholdMbps: Double = 8.0,
        val boostWindowSeconds: Int = 8,
        val idleThresholdMbps: Double = 1.5,
        val idleWindowSeconds: Int = 90,
        val stallDebounceMs: Long = 7000L,
        val healRecheckDelayMs: Long = 20_000L,
        val healLockDurationMs: Long = 300_000L,
        val refreshDataOnStall: Boolean = true,
        val fallbackTo4gOnStall: Boolean = true,
        val autoRestore5gAfterLock: Boolean = true,
        val pauseDuringCall: Boolean = true,
        val dropTo4gOnScreenOff: Boolean = true,
        val dropTo4gOnWifi: Boolean = true,
        val mask4g: String = "01001111101111111111",
        val mask5g: String = "11001111101111111111"
    ) : TriggerSpec() {
        override val summary get() = if (mode == "WATCHDOG_5G_FIRST") {
            "5G Drop Watchdog (Heal + ${healLockDurationMs / 60_000L}m 4G Fallback)"
        } else {
            "Smart 5G Boost (>${boostThresholdMbps} Mbps / <${idleThresholdMbps} Mbps + Stall Heal)"
        }
    }
}

@Serializable
sealed class ConstraintSpec {
    abstract val id: String
    abstract val summary: String

    @Serializable @SerialName("time_window")
    data class TimeWindow(
        override val id: String = UUID.randomUUID().toString(),
        val startHour: Int = 22,
        val endHour: Int = 7
    ) : ConstraintSpec() {
        override val summary get() = "Time between %02d:00 and %02d:00".format(startHour, endHour)
    }

    @Serializable @SerialName("battery_range")
    data class BatteryRange(
        override val id: String = UUID.randomUUID().toString(),
        val minPercent: Int = 0,
        val maxPercent: Int = 100
    ) : ConstraintSpec() {
        override val summary get() = "Battery $minPercent%–$maxPercent%"
    }

    @Serializable @SerialName("charging_req")
    data class ChargingRequired(
        override val id: String = UUID.randomUUID().toString(),
        val mustBeCharging: Boolean = true
    ) : ConstraintSpec() {
        override val summary get() = if (mustBeCharging) "Device is Charging" else "Device is On Battery"
    }

    @Serializable @SerialName("wifi_req")
    data class WifiConnected(
        override val id: String = UUID.randomUUID().toString(),
        val mustBeConnected: Boolean = true
    ) : ConstraintSpec() {
        override val summary get() = if (mustBeConnected) "Wi-Fi Connected" else "Wi-Fi Disconnected"
    }

    @Serializable @SerialName("screen_state")
    data class ScreenState(
        override val id: String = UUID.randomUUID().toString(),
        val screenOn: Boolean = true
    ) : ConstraintSpec() {
        override val summary get() = if (screenOn) "Screen is On" else "Screen is Off"
    }

    @Serializable @SerialName("var_check")
    data class VariableCheck(
        override val id: String = UUID.randomUUID().toString(),
        val leftExpr: String = "%mode",
        val operator: String = "equals", // equals, not_equals, contains, regex, gt, lt
        val rightExpr: String = "work"
    ) : ConstraintSpec() {
        override val summary get() = "$leftExpr $operator $rightExpr"
    }

    // --- v2.3.0: Essentials Parity Constraints ---
    @Serializable @SerialName("power_saving_req")
    data class PowerSavingRequired(
        override val id: String = UUID.randomUUID().toString(),
        val mustBeActive: Boolean = true
    ) : ConstraintSpec() {
        override val summary get() = if (mustBeActive) "Battery Saver is on" else "Battery Saver is off"
    }

    @Serializable @SerialName("calendar_active")
    data class CalendarEventActive(
        override val id: String = UUID.randomUUID().toString(),
        val titleContains: String = "",
        val includeAllDay: Boolean = false,
        val includeDeclined: Boolean = false
    ) : ConstraintSpec() {
        override val summary get() = "Calendar event active${if (titleContains.isNotBlank()) " ('$titleContains')" else ""}"
    }
}

@Serializable
sealed class ActionBlock {
    abstract val id: String
    abstract val label: String
    abstract val phase: Int

    // --- Control Flow & Variables (Phase 1) ---
    @Serializable @SerialName("set_var")
    data class SetVariable(
        override val id: String = UUID.randomUUID().toString(),
        val name: String = "result",
        val valueExpr: String = "@prev",
        val isGlobal: Boolean = false
    ) : ActionBlock() {
        override val label get() = "Set ${if (isGlobal) "Global " else ""}%$name = $valueExpr"
        override val phase get() = 1
    }

    @Serializable @SerialName("if_block")
    data class IfBranch(
        override val id: String = UUID.randomUUID().toString(),
        val leftExpr: String = "@prev",
        val operator: String = "contains",
        val rightExpr: String = "",
        val thenBlocks: List<ActionBlock> = emptyList(),
        val elseBlocks: List<ActionBlock> = emptyList()
    ) : ActionBlock() {
        override val label get() = "If $leftExpr $operator $rightExpr (${thenBlocks.size} / ${elseBlocks.size})"
        override val phase get() = 1
    }

    @Serializable @SerialName("repeat_count")
    data class RepeatCount(
        override val id: String = UUID.randomUUID().toString(),
        val countExpr: String = "3",
        val body: List<ActionBlock> = emptyList()
    ) : ActionBlock() {
        override val label get() = "Repeat $countExpr times (${body.size} blocks)"
        override val phase get() = 1
    }

    @Serializable @SerialName("wait")
    data class WaitDelay(
        override val id: String = UUID.randomUUID().toString(),
        val durationMs: Long = 1000L
    ) : ActionBlock() {
        override val label get() = "Wait ${durationMs}ms"
        override val phase get() = 1
    }

    @Serializable @SerialName("stop")
    data class StopWorkflow(override val id: String = UUID.randomUUID().toString()) : ActionBlock() {
        override val label get() = "Stop Workflow"
        override val phase get() = 1
    }

    @Serializable @SerialName("choose_menu")
    data class ChooseMenu(
        override val id: String = UUID.randomUUID().toString(),
        val prompt: String = "Choose an option",
        val options: List<String> = listOf("Option A", "Option B")
    ) : ActionBlock() {
        override val label get() = "Choose Menu: $prompt"
        override val phase get() = 1
    }

    @Serializable @SerialName("ask_input")
    data class AskInput(
        override val id: String = UUID.randomUUID().toString(),
        val prompt: String = "Enter value",
        val defaultValue: String = ""
    ) : ActionBlock() {
        override val label get() = "Ask Input: $prompt"
        override val phase get() = 1
    }

    // --- Device & Pixel Rules Controls (Phase 1) ---
    @Serializable @SerialName("ringer_mode")
    data class SetRingerMode(
        override val id: String = UUID.randomUUID().toString(),
        val mode: String = "VIBRATE" // NORMAL, VIBRATE, SILENT
    ) : ActionBlock() {
        override val label get() = "Set Ringer: $mode"
        override val phase get() = 1
    }

    @Serializable @SerialName("dnd")
    data class SetDnd(
        override val id: String = UUID.randomUUID().toString(),
        val mode: String = "PRIORITY" // OFF, PRIORITY, ALARMS, NONE
    ) : ActionBlock() {
        override val label get() = "Set Do Not Disturb: $mode"
        override val phase get() = 1
    }

    @Serializable @SerialName("volume")
    data class SetVolume(
        override val id: String = UUID.randomUUID().toString(),
        val stream: String = "MEDIA", // MEDIA, RING, ALARM, NOTIFICATION
        val percent: Int = 50
    ) : ActionBlock() {
        override val label get() = "Set $stream Volume to $percent%"
        override val phase get() = 1
    }

    @Serializable @SerialName("brightness")
    data class SetBrightness(
        override val id: String = UUID.randomUUID().toString(),
        val percent: Int = 50,
        val auto: Boolean = false
    ) : ActionBlock() {
        override val label get() = if (auto) "Set Auto Brightness" else "Set Brightness to $percent%"
        override val phase get() = 1
    }

    @Serializable @SerialName("flashlight")
    data class ToggleFlashlight(
        override val id: String = UUID.randomUUID().toString(),
        val state: String = "TOGGLE" // ON, OFF, TOGGLE
    ) : ActionBlock() {
        override val label get() = "Flashlight: $state"
        override val phase get() = 1
    }

    @Serializable @SerialName("media_control")
    data class MediaControl(
        override val id: String = UUID.randomUUID().toString(),
        val command: String = "PLAY_PAUSE" // PLAY_PAUSE, NEXT, PREVIOUS
    ) : ActionBlock() {
        override val label get() = "Media: $command"
        override val phase get() = 1
    }

    @Serializable @SerialName("vibrate")
    data class Vibrate(
        override val id: String = UUID.randomUUID().toString(),
        val durationMs: Long = 200L
    ) : ActionBlock() {
        override val label get() = "Vibrate (${durationMs}ms)"
        override val phase get() = 1
    }

    @Serializable @SerialName("tts")
    data class SpeakText(
        override val id: String = UUID.randomUUID().toString(),
        val textExpr: String = "@prev"
    ) : ActionBlock() {
        override val label get() = "Speak: $textExpr"
        override val phase get() = 1
    }

    // --- Shortcuts Data, Web & Text (Phase 1) ---
    @Serializable @SerialName("http_request")
    data class HttpRequest(
        override val id: String = UUID.randomUUID().toString(),
        val method: String = "GET",
        val urlExpr: String = "https://httpbin.org/get",
        val headers: Map<String, String> = emptyMap(),
        val bodyExpr: String = ""
    ) : ActionBlock() {
        override val label get() = "HTTP $method $urlExpr"
        override val phase get() = 1
    }

    @Serializable @SerialName("json_extract")
    data class JsonExtract(
        override val id: String = UUID.randomUUID().toString(),
        val inputExpr: String = "@prev",
        val path: String = "url" // dot-separated path e.g. data.items.0.title
    ) : ActionBlock() {
        override val label get() = "JSON Get '$path'"
        override val phase get() = 1
    }

    @Serializable @SerialName("text_transform")
    data class TextTransform(
        override val id: String = UUID.randomUUID().toString(),
        val inputExpr: String = "@prev",
        val operation: String = "TEMPLATE", // TEMPLATE, UPPER, LOWER, TRIM, REPLACE, REGEX_EXTRACT, URL_ENCODE, BASE64_ENCODE, BASE64_DECODE
        val arg1: String = "",
        val arg2: String = ""
    ) : ActionBlock() {
        override val label get() = "Text $operation"
        override val phase get() = 1
    }

    @Serializable @SerialName("math_eval")
    data class MathEval(
        override val id: String = UUID.randomUUID().toString(),
        val expression: String = "@prev * 2"
    ) : ActionBlock() {
        override val label get() = "Calculate: $expression"
        override val phase get() = 1
    }

    @Serializable @SerialName("clipboard")
    data class ClipboardAction(
        override val id: String = UUID.randomUUID().toString(),
        val write: Boolean = true,
        val textExpr: String = "@prev"
    ) : ActionBlock() {
        override val label get() = if (write) "Copy to Clipboard: $textExpr" else "Get Clipboard"
        override val phase get() = 1
    }

    // --- App & System (Phase 1) ---
    @Serializable @SerialName("launch_app")
    data class LaunchApp(
        override val id: String = UUID.randomUUID().toString(),
        val packageName: String = "com.android.settings"
    ) : ActionBlock() {
        override val label get() = "Open App: $packageName"
        override val phase get() = 1
    }

    @Serializable @SerialName("open_url")
    data class OpenUrl(
        override val id: String = UUID.randomUUID().toString(),
        val urlExpr: String = "@prev"
    ) : ActionBlock() {
        override val label get() = "Open URL: $urlExpr"
        override val phase get() = 1
    }

    @Serializable @SerialName("send_intent")
    data class SendIntent(
        override val id: String = UUID.randomUUID().toString(),
        val action: String = "android.intent.action.VIEW",
        val packageName: String = "",
        val dataUriExpr: String = "",
        val broadcast: Boolean = true,
        val extras: Map<String, String> = emptyMap()
    ) : ActionBlock() {
        override val label get() = "Send ${if (broadcast) "Broadcast" else "Activity"} Intent: $action"
        override val phase get() = 1
    }

    @Serializable @SerialName("show_notification")
    data class ShowNotification(
        override val id: String = UUID.randomUUID().toString(),
        val titleExpr: String = "Relay",
        val bodyExpr: String = "@prev"
    ) : ActionBlock() {
        override val label get() = "Notify: $titleExpr"
        override val phase get() = 1
    }

    @Serializable @SerialName("show_toast")
    data class ShowToast(
        override val id: String = UUID.randomUUID().toString(),
        val messageExpr: String = "@prev"
    ) : ActionBlock() {
        override val label get() = "Toast: $messageExpr"
        override val phase get() = 1
    }

    @Serializable @SerialName("share_output")
    data class ShareOutput(
        override val id: String = UUID.randomUUID().toString(),
        val textExpr: String = "@prev"
    ) : ActionBlock() {
        override val label get() = "Share: $textExpr"
        override val phase get() = 1
    }

    // --- Phase 2: Accessibility, Notification Listener & Shizuku ---
    @Serializable @SerialName("ui_tap")
    data class UiTap(
        override val id: String = UUID.randomUUID().toString(),
        val x: Float = 540f,
        val y: Float = 1200f,
        val matchText: String = "" // if non-blank, find node by text and click
    ) : ActionBlock() {
        override val label get() = if (matchText.isNotBlank()) "UI Click '$matchText'" else "UI Tap (${x.toInt()}, ${y.toInt()})"
        override val phase get() = 2
    }

    @Serializable @SerialName("ui_swipe")
    data class UiSwipe(
        override val id: String = UUID.randomUUID().toString(),
        val startX: Float = 540f,
        val startY: Float = 1600f,
        val endX: Float = 540f,
        val endY: Float = 600f,
        val durationMs: Long = 300L
    ) : ActionBlock() {
        override val label get() = "UI Swipe (${startX.toInt()},${startY.toInt()} → ${endX.toInt()},${endY.toInt()})"
        override val phase get() = 2
    }

    @Serializable @SerialName("ui_read_text")
    data class UiReadText(override val id: String = UUID.randomUUID().toString()) : ActionBlock() {
        override val label get() = "UI Read Screen Text"
        override val phase get() = 2
    }

    @Serializable @SerialName("ui_global_action")
    data class UiGlobalAction(
        override val id: String = UUID.randomUUID().toString(),
        val action: String = "HOME" // BACK, HOME, RECENTS, NOTIFICATIONS, SCREENSHOT, LOCK_SCREEN
    ) : ActionBlock() {
        override val label get() = "System Action: $action"
        override val phase get() = 2
    }

    @Serializable @SerialName("notif_action")
    data class NotificationAction(
        override val id: String = UUID.randomUUID().toString(),
        val packageFilter: String = "",
        val dismiss: Boolean = true,
        val replyTextExpr: String = ""
    ) : ActionBlock() {
        override val label get() = if (replyTextExpr.isNotBlank()) "Auto-Reply Notification" else "Dismiss Notifications"
        override val phase get() = 2
    }

    @Serializable @SerialName("shizuku_shell")
    data class ShizukuShell(
        override val id: String = UUID.randomUUID().toString(),
        val commandExpr: String = "echo hello from shizuku"
    ) : ActionBlock() {
        override val label get() = "Shizuku Shell: $commandExpr"
        override val phase get() = 2
    }

    @Serializable @SerialName("shizuku_radio")
    data class ShizukuToggleRadio(
        override val id: String = UUID.randomUUID().toString(),
        val target: String = "MOBILE_DATA", // MOBILE_DATA, AIRPLANE, NFC, LOCATION
        val enable: Boolean = true
    ) : ActionBlock() {
        override val label get() = "Shizuku $target: ${if (enable) "ON" else "OFF"}"
        override val phase get() = 2
    }

    // --- Phase 3: Tasker Plugin Bridge, JS Engine, Floating Scene, Root ---
    @Serializable @SerialName("tasker_plugin")
    data class TaskerPlugin(
        override val id: String = UUID.randomUUID().toString(),
        val pluginPackage: String = "",
        val pluginClass: String = "",
        val blurb: String = "Select Tasker/Locale Plugin",
        val extras: Map<String, String> = emptyMap()
    ) : ActionBlock() {
        override val label get() = "Tasker Plugin: $blurb"
        override val phase get() = 3
    }

    @Serializable @SerialName("eval_expr")
    data class EvalExpression(
        override val id: String = UUID.randomUUID().toString(),
        val expression: String = "{{@prev | default(Relay Ready) | trim | upper}}"
    ) : ActionBlock() {
        override val label get() = "Evaluate Expression"
        override val phase get() = 1
    }

    @Serializable @SerialName("overlay_scene")
    data class ShowOverlayScene(
        override val id: String = UUID.randomUUID().toString(),
        val titleExpr: String = "Quick Panel",
        val bodyExpr: String = "@prev",
        val buttonLabel: String = "Dismiss",
        val buttonWorkflowId: String = ""
    ) : ActionBlock() {
        override val label get() = "Show Overlay Scene: $titleExpr"
        override val phase get() = 3
    }

    @Serializable @SerialName("root_shell")
    data class RootShell(
        override val id: String = UUID.randomUUID().toString(),
        val commandExpr: String = "id"
    ) : ActionBlock() {
        override val label get() = "Root Shell (su): $commandExpr"
        override val phase get() = 3
    }

    // --- Phase 4: AI, Termux & Desktop Bridge ---
    @Serializable @SerialName("ai_prompt")
    data class AiPrompt(
        override val id: String = UUID.randomUUID().toString(),
        val provider: String = "GEMINI",
        val model: String = "gemini-2.5-flash",
        val endpointUrl: String = "",
        val apiKeyVar: String = "gemini_api_key",
        val systemPrompt: String = "You are a concise Android automation assistant.",
        val promptExpr: String = "@prev"
    ) : ActionBlock() {
        override val label get() = "AI ($provider / $model): ${promptExpr.take(32)}"
        override val phase get() = 4
    }

    @Serializable @SerialName("termux_command")
    data class TermuxCommand(
        override val id: String = UUID.randomUUID().toString(),
        val executablePath: String = "/data/data/com.termux/files/usr/bin/bash",
        val argumentsExpr: String = "-lc \"echo hello from relay\"",
        val workingDir: String = "/data/data/com.termux/files/home",
        val background: Boolean = true,
        val waitForResult: Boolean = true
    ) : ActionBlock() {
        override val label get() = "Termux: ${argumentsExpr.take(36)}"
        override val phase get() = 4
    }

    @Serializable @SerialName("desktop_bridge")
    data class DesktopBridge(
        override val id: String = UUID.randomUUID().toString(),
        val baseUrlExpr: String = "http://100.64.0.1:8765/relay",
        val tokenVar: String = "desktop_token",
        val actionName: String = "notify",
        val payloadExpr: String = "@prev"
    ) : ActionBlock() {
        override val label get() = "Desktop Bridge ($actionName)"
        override val phase get() = 4
    }

    // --- Shortcuts Parity: Collections, Sub-Workflows & Quick Look ---
    @Serializable @SerialName("repeat_each")
    data class RepeatEach(
        override val id: String = UUID.randomUUID().toString(),
        val inputExpr: String = "@prev",
        val delimiter: String = "\n",
        val body: List<ActionBlock> = emptyList()
    ) : ActionBlock() {
        override val label get() = "Repeat with Each in $inputExpr (${body.size} blocks)"
        override val phase get() = 1
    }

    @Serializable @SerialName("list_op")
    data class ListOperation(
        override val id: String = UUID.randomUUID().toString(),
        val inputExpr: String = "@prev",
        val operation: String = "SPLIT", // SPLIT, JOIN, FILTER_CONTAINS, SORT_ASC, SORT_DESC, UNIQUE, FIRST, LAST, COUNT, REVERSE
        val arg: String = "\n"
    ) : ActionBlock() {
        override val label get() = "List $operation"
        override val phase get() = 1
    }

    @Serializable @SerialName("dict_op")
    data class DictionaryOperation(
        override val id: String = UUID.randomUUID().toString(),
        val inputExpr: String = "@prev",
        val operation: String = "SET", // CREATE, SET, GET, DELETE, KEYS, VALUES
        val keyExpr: String = "key",
        val valueExpr: String = "value"
    ) : ActionBlock() {
        override val label get() = "Dictionary $operation '$keyExpr'"
        override val phase get() = 1
    }

    @Serializable @SerialName("run_workflow")
    data class RunWorkflow(
        override val id: String = UUID.randomUUID().toString(),
        val workflowId: String = "",
        val workflowName: String = "Select Workflow",
        val inputExpr: String = "@prev"
    ) : ActionBlock() {
        override val label get() = "Run Workflow: ${workflowName.ifBlank { workflowId }}"
        override val phase get() = 1
    }

    @Serializable @SerialName("quick_look")
    data class QuickLook(
        override val id: String = UUID.randomUUID().toString(),
        val titleExpr: String = "Quick Look",
        val contentExpr: String = "@prev"
    ) : ActionBlock() {
        override val label get() = "Quick Look: $titleExpr"
        override val phase get() = 1
    }

    // --- Shortcuts Parity: File, Image, PDF & ML Kit OCR ---
    @Serializable @SerialName("file_op")
    data class FileOperation(
        override val id: String = UUID.randomUUID().toString(),
        val operation: String = "WRITE", // READ, WRITE, APPEND, LIST, DELETE, ZIP, UNZIP
        val pathExpr: String = "notes.txt",
        val contentExpr: String = "@prev"
    ) : ActionBlock() {
        override val label get() = "File $operation: $pathExpr"
        override val phase get() = 1
    }

    @Serializable @SerialName("image_transform")
    data class ImageTransform(
        override val id: String = UUID.randomUUID().toString(),
        val inputUriExpr: String = "@prev",
        val operation: String = "RESIZE", // RESIZE, CONVERT_JPEG, CONVERT_PNG, CONVERT_WEBP, GRAYSCALE, CROP_SQUARE
        val width: Int = 1080,
        val quality: Int = 85
    ) : ActionBlock() {
        override val label get() = "Image $operation (${width}px)"
        override val phase get() = 1
    }

    @Serializable @SerialName("make_pdf")
    data class MakePdf(
        override val id: String = UUID.randomUUID().toString(),
        val titleExpr: String = "Relay Document",
        val contentExpr: String = "@prev",
        val isImageUri: Boolean = false
    ) : ActionBlock() {
        override val label get() = "Make PDF: $titleExpr"
        override val phase get() = 1
    }

    @Serializable @SerialName("ocr_text")
    data class OcrExtractText(
        override val id: String = UUID.randomUUID().toString(),
        val imageUriExpr: String = "@prev"
    ) : ActionBlock() {
        override val label get() = "OCR Extract Text (ML Kit)"
        override val phase get() = 1
    }

    // --- Shortcuts Parity: Date, Calendar, Contacts, Alarms, Location & Device ---
    @Serializable @SerialName("date_math")
    data class DateMath(
        override val id: String = UUID.randomUUID().toString(),
        val operation: String = "NOW", // NOW, FORMAT, ADD_MINUTES, ADD_HOURS, ADD_DAYS, ISO_8601, EPOCH_MS
        val inputExpr: String = "",
        val formatPattern: String = "yyyy-MM-dd HH:mm",
        val amount: Int = 0
    ) : ActionBlock() {
        override val label get() = "Date $operation ($formatPattern)"
        override val phase get() = 1
    }

    @Serializable @SerialName("calendar_action")
    data class CalendarAction(
        override val id: String = UUID.randomUUID().toString(),
        val operation: String = "FIND_TODAY", // FIND_TODAY, FIND_UPCOMING, CREATE_EVENT
        val titleExpr: String = "Relay Event",
        val notesExpr: String = "@prev",
        val offsetMinutes: Int = 30,
        val durationMinutes: Int = 60
    ) : ActionBlock() {
        override val label get() = "Calendar: $operation"
        override val phase get() = 1
    }

    @Serializable @SerialName("contacts_action")
    data class ContactsAction(
        override val id: String = UUID.randomUUID().toString(),
        val queryExpr: String = "@prev"
    ) : ActionBlock() {
        override val label get() = "Find Contacts: $queryExpr"
        override val phase get() = 1
    }

    @Serializable @SerialName("alarm_timer")
    data class AlarmTimerAction(
        override val id: String = UUID.randomUUID().toString(),
        val mode: String = "TIMER", // TIMER, ALARM
        val labelExpr: String = "Relay Timer",
        val hourOrSeconds: Int = 300,
        val minute: Int = 0
    ) : ActionBlock() {
        override val label get() = if (mode == "ALARM") "Set Alarm %02d:%02d".format(hourOrSeconds, minute) else "Start Timer (${hourOrSeconds}s)"
        override val phase get() = 1
    }

    @Serializable @SerialName("get_location")
    data class GetLocation(
        override val id: String = UUID.randomUUID().toString(),
        val includeAddress: Boolean = true
    ) : ActionBlock() {
        override val label get() = "Get Current Location"
        override val phase get() = 1
    }

    @Serializable @SerialName("device_details")
    data class GetDeviceDetails(
        override val id: String = UUID.randomUUID().toString(),
        val metric: String = "BATTERY" // BATTERY, WIFI_SSID, MODEL, ANDROID_VERSION, STORAGE_FREE_MB, IP_ADDRESS, SCREEN_BRIGHTNESS
    ) : ActionBlock() {
        override val label get() = "Device Detail: $metric"
        override val phase get() = 1
    }

    // --- v1.4.0: Tasker & MacroDroid Two-Way Bridges ---
    @Serializable @SerialName("run_tasker_task")
    data class RunTaskerTask(
        override val id: String = UUID.randomUUID().toString(),
        val taskName: String = "My Tasker Task",
        val par1Expr: String = "@prev",
        val par2Expr: String = ""
    ) : ActionBlock() {
        override val label get() = "Tasker Task: $taskName"
        override val phase get() = 3
    }

    @Serializable @SerialName("macrodroid_trigger")
    data class MacroDroidTrigger(
        override val id: String = UUID.randomUUID().toString(),
        val mode: String = "WEBHOOK", // WEBHOOK or INTENT
        val targetExpr: String = "https://trigger.macrodroid.com/<device_id>/<identifier>",
        val payloadExpr: String = "@prev"
    ) : ActionBlock() {
        override val label get() = "MacroDroid ($mode): ${targetExpr.take(30)}"
        override val phase get() = 3
    }

    // --- v2.3.0: Essentials Parity First-Class Actions ---
    @Serializable @SerialName("set_power_saving")
    data class SetPowerSaving(
        override val id: String = UUID.randomUUID().toString(),
        val enabled: Boolean = true
    ) : ActionBlock() {
        override val label get() = if (enabled) "Turn on Battery Saver" else "Turn off Battery Saver"
        override val phase get() = 2
    }

    @Serializable @SerialName("set_dark_theme")
    data class SetDarkTheme(
        override val id: String = UUID.randomUUID().toString(),
        val mode: String = "TOGGLE" // ON, OFF, TOGGLE
    ) : ActionBlock() {
        override val label get() = "Dark theme: $mode"
        override val phase get() = 2
    }

    @Serializable @SerialName("set_auto_brightness")
    data class SetAutoBrightness(
        override val id: String = UUID.randomUUID().toString(),
        val mode: String = "TOGGLE" // ON, OFF, TOGGLE
    ) : ActionBlock() {
        override val label get() = "Adaptive brightness: $mode"
        override val phase get() = 1
    }

    @Serializable @SerialName("set_caffeinate")
    data class SetCaffeinate(
        override val id: String = UUID.randomUUID().toString(),
        val enabled: Boolean = true,
        val durationMinutes: Int = 30
    ) : ActionBlock() {
        override val label get() = if (enabled) "Keep screen awake (${durationMinutes}m)" else "Stop keeping screen awake"
        override val phase get() = 1
    }

    @Serializable @SerialName("set_device_effects")
    data class SetDeviceEffects(
        override val id: String = UUID.randomUUID().toString(),
        val enabled: Boolean = true,
        val grayscale: Boolean = false,
        val suppressAmbient: Boolean = false,
        val dimWallpaper: Boolean = false,
        val nightMode: Boolean = false
    ) : ActionBlock() {
        override val label get() = if (enabled) "Enable display effects" else "Disable display effects"
        override val phase get() = 1
    }

    @Serializable @SerialName("set_charging_mode")
    data class SetChargingMode(
        override val id: String = UUID.randomUUID().toString(),
        val mode: String = "ADAPTIVE" // OFF, ADAPTIVE, LIMITED
    ) : ActionBlock() {
        override val label get() = "Charging optimization: $mode"
        override val phase get() = 2
    }

    @Serializable @SerialName("set_custom_setting")
    data class SetCustomSetting(
        override val id: String = UUID.randomUUID().toString(),
        val table: String = "SYSTEM", // SYSTEM, SECURE, GLOBAL
        val key: String = "show_touches",
        val valueExpr: String = "1"
    ) : ActionBlock() {
        override val label get() = "Setting ($table): $key = $valueExpr"
        override val phase get() = 2
    }

    @Serializable @SerialName("freeze_apps")
    data class FreezeApps(
        override val id: String = UUID.randomUUID().toString(),
        val mode: String = "FREEZE", // FREEZE, UNFREEZE
        val packagesExpr: String = ""
    ) : ActionBlock() {
        override val label get() = "${if (mode.equals("UNFREEZE", true)) "Unfreeze" else "Freeze"} apps: ${packagesExpr.ifBlank { "(none)" }.take(28)}"
        override val phase get() = 2
    }

    @Serializable @SerialName("set_keyboard")
    data class SetKeyboard(
        override val id: String = UUID.randomUUID().toString(),
        val imeIdExpr: String = ""
    ) : ActionBlock() {
        override val label get() = "Switch keyboard: ${imeIdExpr.ifBlank { "(select IME)" }.take(28)}"
        override val phase get() = 2
    }

    @Serializable @SerialName("launch_activity")
    data class LaunchActivity(
        override val id: String = UUID.randomUUID().toString(),
        val packageName: String = "",
        val className: String = "",
        val useRoot: Boolean = false
    ) : ActionBlock() {
        override val label get() = "Launch activity: ${className.substringAfterLast('.').ifBlank { packageName.ifBlank { "(set component)" } }}"
        override val phase get() = 1
    }

    @Serializable @SerialName("system_quick_action")
    data class SystemQuickAction(
        override val id: String = UUID.randomUUID().toString(),
        val action: String = "SCREEN_OFF" // SCREEN_OFF, TAKE_SCREENSHOT, OPEN_CAMERA, OPEN_VIDEO_CAMERA, OPEN_QR_SCANNER, OPEN_NOW_PLAYING, LIKE_CURRENT_SONG, PIN_APP, SPLIT_SCREEN, CIRCLE_TO_SEARCH
    ) : ActionBlock() {
        override val label get() = "Quick action: $action"
        override val phase get() = 2
    }
}

@Serializable
data class Workflow(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val description: String = "",
    val kind: WorkflowKind = WorkflowKind.SHORTCUT,
    val enabled: Boolean = true,
    val accentHex: Long = 0xFF3F51B5,
    val triggers: List<TriggerSpec> = listOf(TriggerSpec.Manual()),
    val constraintMode: ConstraintMode = ConstraintMode.ALL,
    val constraints: List<ConstraintSpec> = emptyList(),
    val actions: List<ActionBlock> = emptyList(),
    val exitActions: List<ActionBlock> = emptyList(),
    val allowExternalTrigger: Boolean = false,
    val updatedAtMs: Long = System.currentTimeMillis()
)

@Serializable
data class VariableEntry(
    val key: String,
    val value: String,
    val isSecret: Boolean = false,
    val updatedAtMs: Long = System.currentTimeMillis()
)

@Serializable
data class BlockTrace(
    val blockId: String,
    val blockLabel: String,
    val success: Boolean,
    val outputPreview: String,
    val durationMs: Long,
    val error: String? = null
)

@Serializable
data class ExecutionLog(
    val id: String = UUID.randomUUID().toString(),
    val workflowId: String,
    val workflowName: String,
    val triggerSource: String,
    val timestampMs: Long = System.currentTimeMillis(),
    val success: Boolean,
    val summary: String,
    val traces: List<BlockTrace> = emptyList()
)

@Serializable
data class RelayBackupBundle(
    val schemaVersion: Int = 1,
    val exportedAtMs: Long = System.currentTimeMillis(),
    val workflows: List<Workflow>,
    val variables: List<VariableEntry> = emptyList()
)
