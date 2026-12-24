package com.relay.automation.data

import com.relay.automation.model.*

object StarterGallery {
    fun templates(): List<Workflow> = listOf(
        Workflow(
            id = "tpl_ocr_quicklook",
            name = "Share Image -> OCR -> Quick Look",
            description = "Share any screenshot or photo to extract text with on-device ML Kit OCR, copy it, and preview in Quick Look.",
            kind = WorkflowKind.SHORTCUT,
            enabled = true,
            accentHex = 0xFF00838F,
            triggers = listOf(TriggerSpec.ShareSheet(mimeFilter = "image/*"), TriggerSpec.Manual()),
            actions = listOf(
                ActionBlock.OcrExtractText(imageUriExpr = "@prev"),
                ActionBlock.ClipboardAction(write = true, textExpr = "@prev"),
                ActionBlock.QuickLook(titleExpr = "Extracted OCR Text", contentExpr = "@prev")
            )
        ),
        Workflow(
            id = "tpl_morning_brief",
            name = "Morning Brief (Calendar + Battery + GPS)",
            description = "Pulls today's date, battery %, current address, and today's Calendar events into one Quick Look briefing.",
            kind = WorkflowKind.SHORTCUT,
            enabled = true,
            accentHex = 0xFFEF6C00,
            triggers = listOf(TriggerSpec.Manual(), TriggerSpec.QuickTile(tileSlot = 2)),
            actions = listOf(
                ActionBlock.DateMath(operation = "NOW", formatPattern = "EEE, MMM d HH:mm"),
                ActionBlock.SetVariable(name = "now_str", valueExpr = "@prev"),
                ActionBlock.GetDeviceDetails(metric = "BATTERY"),
                ActionBlock.SetVariable(name = "bat", valueExpr = "@prev"),
                ActionBlock.CalendarAction(operation = "FIND_TODAY"),
                ActionBlock.QuickLook(
                    titleExpr = "Morning Brief",
                    contentExpr = "Time: %now_str\nBattery: %bat%\n\nToday's Events:\n@prev"
                )
            )
        ),
        Workflow(
            id = "tpl_text_to_pdf",
            name = "Quick Note -> Make PDF",
            description = "Prompts for text (or uses clipboard), renders a clean multi-page PDF, and notifies with the file URI.",
            kind = WorkflowKind.SHORTCUT,
            enabled = true,
            accentHex = 0xFFAD1457,
            triggers = listOf(TriggerSpec.Manual()),
            actions = listOf(
                ActionBlock.AskInput(prompt = "Enter text for your PDF", defaultValue = "%clipboard"),
                ActionBlock.MakePdf(titleExpr = "Relay Note", contentExpr = "@prev", isImageUri = false),
                ActionBlock.ShowNotification(titleExpr = "PDF Created", bodyExpr = "Saved: @prev")
            )
        ),
        Workflow(
            id = "tpl_termux_sysinfo",
            name = "Termux System Check -> Quick Look",
            description = "Runs a Termux shell command, captures stdout/stderr/exit code, and previews the output in Quick Look.",
            kind = WorkflowKind.SHORTCUT,
            enabled = true,
            accentHex = 0xFF2E7D32,
            triggers = listOf(TriggerSpec.Manual(), TriggerSpec.QuickTile(tileSlot = 3)),
            actions = listOf(
                ActionBlock.TermuxCommand(
                    executablePath = "/data/data/com.termux/files/usr/bin/sh",
                    argumentsExpr = "-c \"uname -a && uptime && df -h /data | tail -n 1\"",
                    workingDir = "/data/data/com.termux/files/home",
                    background = true,
                    waitForResult = true
                ),
                ActionBlock.QuickLook(
                    titleExpr = "Termux Output (exit %termux_exit_code)",
                    contentExpr = "@prev"
                )
            )
        ),
        Workflow(
            id = "tpl_list_dedupe_sort",
            name = "Clipboard List: Dedupe & Sort",
            description = "Splits clipboard lines, removes duplicates, sorts A-Z, copies back, and previews in Quick Look.",
            kind = WorkflowKind.SHORTCUT,
            enabled = true,
            accentHex = 0xFF4527A0,
            triggers = listOf(TriggerSpec.Manual()),
            actions = listOf(
                ActionBlock.ClipboardAction(write = false),
                ActionBlock.ListOperation(inputExpr = "@prev", operation = "SPLIT", arg = "\n"),
                ActionBlock.ListOperation(inputExpr = "@prev", operation = "UNIQUE", arg = "\n"),
                ActionBlock.ListOperation(inputExpr = "@prev", operation = "SORT_ASC", arg = "\n"),
                ActionBlock.ListOperation(inputExpr = "@prev", operation = "JOIN", arg = "\n"),
                ActionBlock.ClipboardAction(write = true, textExpr = "@prev"),
                ActionBlock.QuickLook(titleExpr = "Sorted Unique List", contentExpr = "@prev")
            )
        ),
        Workflow(
            id = "tpl_battery_saver_dark",
            name = "Battery Saver -> Dark Theme & Dim",
            description = "Switches to dark theme and lowers brightness whenever Battery Saver turns on, and restores on exit.",
            kind = WorkflowKind.RULE,
            enabled = false,
            accentHex = 0xFF37474F,
            triggers = listOf(TriggerSpec.PowerSavingState(enabled = true)),
            actions = listOf(
                ActionBlock.SetDarkTheme(mode = "ON"),
                ActionBlock.SetBrightness(percent = 25, auto = false)
            ),
            exitActions = listOf(
                ActionBlock.SetAutoBrightness(mode = "ON")
            )
        ),
        Workflow(
            id = "tpl_meeting_calendar_dnd",
            name = "Meeting Mode (Active Calendar -> DND)",
            description = "Enables Priority Do Not Disturb and vibrate when a calendar event is currently active.",
            kind = WorkflowKind.RULE,
            enabled = false,
            accentHex = 0xFF1565C0,
            triggers = listOf(TriggerSpec.ScreenEvent(event = "SCREEN_ON")),
            constraints = listOf(ConstraintSpec.CalendarEventActive(includeAllDay = false, includeDeclined = false)),
            actions = listOf(
                ActionBlock.SetDnd(mode = "PRIORITY"),
                ActionBlock.SetRingerMode(mode = "VIBRATE")
            )
        ),
        Workflow(
            id = "tpl_smart_5g_boost",
            name = "Smart 5G Boost & Stall Healer",
            description = "Stays on stable 4G by default, boosts to 5G above 8 Mbps (8s), holds 5G for 90s idle before dropping, heals stalls (with 20s recheck & silent-stall probe), and backs off 5m/15m/30m on bad 5G towers.",
            kind = WorkflowKind.RULE,
            enabled = false,
            accentHex = 0xFF00695C,
            triggers = listOf(TriggerSpec.Smart5gBoost()),
            actions = emptyList()
        ),
        Workflow(
            id = "tpl_5g_watchdog",
            name = "5G Drop Watchdog (Auto-Heal + Smart Backoff)",
            description = "Stays on 5G, detects drops & silent blackholes, heals data with a 20s validation window, falls back to 4G with 5m -> 15m -> 30m backoff on repeat drops, and auto-restores 5G. Pauses during calls and Wi-Fi.",
            kind = WorkflowKind.RULE,
            enabled = false,
            accentHex = 0xFF00796B,
            triggers = listOf(
                TriggerSpec.Smart5gBoost(
                    mode = "WATCHDOG_5G_FIRST",
                    stallDebounceMs = 7000L,
                    healRecheckDelayMs = 20_000L,
                    healLockDurationMs = 300_000L,
                    refreshDataOnStall = true,
                    fallbackTo4gOnStall = true,
                    autoRestore5gAfterLock = true,
                    pauseDuringCall = true,
                    dropTo4gOnScreenOff = false,
                    dropTo4gOnWifi = true
                )
            ),
            actions = emptyList()
        )
    )
}
