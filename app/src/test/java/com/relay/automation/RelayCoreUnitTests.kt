package com.relay.automation

import android.content.Context
import com.relay.automation.data.CloudSyncManager
import com.relay.automation.data.RelayHttpClient
import com.relay.automation.data.SecretVault
import com.relay.automation.engine.ExecutionContext
import com.relay.automation.engine.ExpressionResolver
import com.relay.automation.engine.KotlinExpressionEngine
import com.relay.automation.engine.MediaFileExecutors
import com.relay.automation.model.*
import com.relay.automation.engine.ActionExecutors
import com.relay.automation.engine.WorkflowRunner
import com.relay.automation.service.RelayForegroundService
import com.relay.automation.service.ShareEntryActivity
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import org.mockito.Mockito
import java.io.File

class RelayCoreUnitTests {
    private val dummyContext: Context = Mockito.mock(Context::class.java)

    private val json = Json {
        prettyPrint = false
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Test
    fun expressionResolver_resolvesTokensAndMath() {
        val ctx = ExecutionContext(
            appContext = dummyContext,
            initialInput = TypedValue.Text("hello"),
            globalVars = mutableMapOf("api_host" to "example.com"),
            localVars = mutableMapOf("user" to "alex"),
            blockOutputs = mutableMapOf("step1" to TypedValue.Number(42.0))
        )
        ctx.lastOutput = TypedValue.Text("world")

        assertEquals(
            "world / alex / example.com / 42 / hello",
            ExpressionResolver.resolve("@prev / %user / %api_host / @step1 / %input", ctx)
        )
        assertEquals(14.0, ExpressionResolver.evalMath("2 + 3 * 4"), 0.0001)
        assertEquals(20.0, ExpressionResolver.evalMath("(2 + 3) * 4"), 0.0001)
        assertTrue(ExpressionResolver.compare("Relay v2.2.0", "contains", "2.2"))
        assertTrue(ExpressionResolver.compare("100", "gt", "25"))
        assertFalse(ExpressionResolver.compare("abc", "regex", "^[0-9]+$"))
    }

    @Test
    fun kotlinExpressionEngine_evaluatesSandboxedPipelines() {
        val ctx = ExecutionContext(
            appContext = dummyContext,
            initialInput = TypedValue.Text("  hello relay  ")
        )
        val formatted = KotlinExpressionEngine.evaluate(
            "{{@prev | default(Relay Ready) | trim | upper}} [{{@prev | trim | len}} chars]",
            ctx
        )
        assertEquals("HELLO RELAY [11 chars]", formatted)

        val emptyCtx = ExecutionContext(appContext = dummyContext, initialInput = TypedValue.Empty)
        assertEquals(
            "RELAY READY",
            KotlinExpressionEngine.evaluate("@prev | default(Relay Ready) | upper", emptyCtx)
        )

        val jsonCtx = ExecutionContext(
            appContext = dummyContext,
            initialInput = TypedValue.Json("""{"user":{"name":"Sam"}}""")
        )
        assertEquals("Sam", KotlinExpressionEngine.evaluate("@prev | json(user.name)", jsonCtx))
    }

    @Test
    fun cloudSync_encryptDecryptRoundTripAndWrongPassphraseFails() {
        val sample = """{"workflows":[{"id":"w1","name":"Test"}]}"""
        val envelope = CloudSyncManager.encryptToEnvelope(sample, "correct-horse-battery")
        assertFalse(envelope.contains("Test"))
        assertTrue(envelope.contains("600000"))
        val decrypted = CloudSyncManager.decryptFromEnvelope(envelope, "correct-horse-battery")
        assertEquals(sample, decrypted)

        var failed = false
        try {
            CloudSyncManager.decryptFromEnvelope(envelope, "wrong-passphrase")
        } catch (_: Throwable) {
            failed = true
        }
        assertTrue("Wrong passphrase must fail GCM auth tag", failed)
    }

    @Test
    fun securityGuards_blockPathTraversalAndSelfWebhookSsrf() {
        val tmpDir = File(System.getProperty("java.io.tmpdir"), "relay_unit_sandbox").apply { mkdirs() }
        Mockito.`when`(dummyContext.getExternalFilesDir("relay_files")).thenReturn(tmpDir)

        val safe = MediaFileExecutors.resolveTargetFile(dummyContext, "notes/todo.txt")
        assertTrue(safe.canonicalPath.startsWith(tmpDir.canonicalPath))

        var traversalBlocked = false
        try {
            MediaFileExecutors.resolveTargetFile(dummyContext, "../../databases/relay_automation.db")
        } catch (_: SecurityException) {
            traversalBlocked = true
        }
        assertTrue("Path traversal must throw SecurityException", traversalBlocked)

        var ssrfBlocked = false
        try {
            RelayHttpClient.assertNotSelfWebhook("http://127.0.0.1:8765/run/test")
        } catch (_: SecurityException) {
            ssrfBlocked = true
        }
        assertTrue("Loopback self-webhook SSRF must be blocked", ssrfBlocked)

        assertTrue(SecretVault.constantTimeEquals("abc123", "abc123"))
        assertFalse(SecretVault.constantTimeEquals("abc123", "abc124"))
    }

    @Test
    fun foregroundService_isStrictlyDemandDriven() {
        val manualOnly = listOf(
            Workflow(id = "m1", name = "Manual", enabled = true, triggers = listOf(TriggerSpec.Manual())),
            Workflow(id = "r1", name = "Disabled Rule", enabled = false, triggers = listOf(TriggerSpec.WifiState()))
        )
        assertFalse(RelayForegroundService.needsLiveForegroundService(manualOnly))

        val activeRule = listOf(
            Workflow(id = "r2", name = "Active Rule", enabled = true, triggers = listOf(TriggerSpec.ChargingState()))
        )
        assertTrue(RelayForegroundService.needsLiveForegroundService(activeRule))
    }

    @Test
    fun workflowJson_roundTripsAllTriggerConstraintAndActionTypes() {
        val wf = Workflow(
            id = "wf_test_roundtrip",
            name = "Full Matrix",
            kind = WorkflowKind.RULE,
            allowExternalTrigger = true,
            triggers = listOf(
                TriggerSpec.Manual(),
                TriggerSpec.ShareSheet(mimeFilter = "image/*"),
                TriggerSpec.QuickTile(tileSlot = 2),
                TriggerSpec.DeepLink(slug = "go"),
                TriggerSpec.Webhook(slug = "hook"),
                TriggerSpec.TimeSchedule(hour = 8, minute = 30, daysOfWeek = listOf(1, 3, 5)),
                TriggerSpec.WifiState(onConnect = true, ssidFilter = "Office"),
                TriggerSpec.Geofence(label = "Home", latitude = 28.4, longitude = 77.3, radiusMeters = 200f)
            ),
            constraints = listOf(
                ConstraintSpec.TimeWindow(startHour = 22, endHour = 7),
                ConstraintSpec.BatteryRange(minPercent = 10, maxPercent = 90),
                ConstraintSpec.ChargingRequired(mustBeCharging = true),
                ConstraintSpec.WifiConnected(mustBeConnected = true),
                ConstraintSpec.VariableCheck(leftExpr = "%mode", operator = "equals", rightExpr = "work")
            ),
            actions = listOf(
                ActionBlock.HttpRequest(urlExpr = "https://httpbin.org/get", method = "GET"),
                ActionBlock.JsonExtract(path = "origin"),
                ActionBlock.EvalExpression(expression = "{{@prev | trim | upper}}"),
                ActionBlock.IfBranch(
                    leftExpr = "@prev",
                    operator = "not_equals",
                    rightExpr = "",
                    thenBlocks = listOf(ActionBlock.ShowToast(messageExpr = "OK: @prev")),
                    elseBlocks = listOf(ActionBlock.StopWorkflow())
                ),
                ActionBlock.MakePdf(titleExpr = "Report", contentExpr = "@prev"),
                ActionBlock.OcrExtractText(imageUriExpr = "%input"),
                ActionBlock.TermuxCommand(executablePath = "/data/data/com.termux/files/usr/bin/uname", argumentsExpr = "-a")
            ),
            exitActions = listOf(ActionBlock.SetDnd(mode = "ALL"))
        )

        val encoded = json.encodeToString(wf)
        val decoded = json.decodeFromString<Workflow>(encoded)
        assertEquals(wf.id, decoded.id)
        assertTrue(decoded.allowExternalTrigger)
        assertEquals(wf.triggers.size, decoded.triggers.size)
        assertEquals(wf.constraints.size, decoded.constraints.size)
        assertEquals(wf.actions.size, decoded.actions.size)
        assertEquals(wf.exitActions.size, decoded.exitActions.size)
    }

    @Test
    fun v221SecurityGuards_validateShareUriUrlSchemesAndPrivilegedBlocks() {
        // ShareEntryActivity URI confusion guard
        assertTrue(ShareEntryActivity.isSafeExternalShareUri("content", "com.google.android.apps.photos.contentprovider", "com.relay.automation.fileprovider"))
        assertFalse(ShareEntryActivity.isSafeExternalShareUri("file", "", "com.relay.automation.fileprovider"))
        assertFalse(ShareEntryActivity.isSafeExternalShareUri("content", "com.relay.automation.fileprovider", "com.relay.automation.fileprovider"))
        assertFalse(ShareEntryActivity.isSafeExternalShareUri("content", null, "com.relay.automation.fileprovider"))

        // OpenUrl scheme allowlist guard
        assertTrue(ActionExecutors.isAllowedOpenUrlScheme("https://example.com/path"))
        assertTrue(ActionExecutors.isAllowedOpenUrlScheme("http://example.com"))
        assertTrue(ActionExecutors.isAllowedOpenUrlScheme("mailto:test@example.com"))
        assertFalse(ActionExecutors.isAllowedOpenUrlScheme("file:///data/data/com.relay.automation/databases/relay.db"))
        assertFalse(ActionExecutors.isAllowedOpenUrlScheme("content://com.relay.automation.fileprovider/relay_files/a.txt"))
        assertFalse(ActionExecutors.isAllowedOpenUrlScheme("relay://run?id=tpl_morning_brief"))
        assertFalse(ActionExecutors.isAllowedOpenUrlScheme("intent:#Intent;end"))

        // Expanded WorkflowRunner trust-boundary privileged block list
        assertTrue(WorkflowRunner.isPrivilegedBlock(ActionBlock.RunTaskerTask(taskName = "T")))
        assertTrue(WorkflowRunner.isPrivilegedBlock(ActionBlock.MacroDroidTrigger(targetExpr = "M")))
        assertTrue(WorkflowRunner.isPrivilegedBlock(ActionBlock.FileOperation(operation = "READ", pathExpr = "a.txt")))
        assertTrue(WorkflowRunner.isPrivilegedBlock(ActionBlock.GetLocation()))
        assertTrue(WorkflowRunner.isPrivilegedBlock(ActionBlock.OpenUrl(urlExpr = "https://example.com")))
        assertFalse(WorkflowRunner.isPrivilegedBlock(ActionBlock.ShowNotification(titleExpr = "Hi", bodyExpr = "Ok")))
        assertFalse(WorkflowRunner.isPrivilegedBlock(ActionBlock.EvalExpression(expression = "1+1")))
    }

    @Test
    fun v223SecurityGuards_blockZipSlipLoopbackVariantsAndCleartextWebDav() {
        val destDir = File(System.getProperty("java.io.tmpdir"), "relay_unzip_dir").apply { mkdirs() }
        assertTrue(MediaFileExecutors.isSafeZipEntry(destDir, "folder/note.txt"))
        assertFalse(MediaFileExecutors.isSafeZipEntry(destDir, "../relay_unzip_dir_evil/pwn.txt"))
        assertFalse(MediaFileExecutors.isSafeZipEntry(destDir, "../../etc/passwd"))
        assertFalse(MediaFileExecutors.isSafeZipEntry(destDir, ""))

        // Expanded IPv4/IPv6 loopback SSRF checks
        assertTrue(RelayHttpClient.isLoopbackOrAnyLocalHost("127.0.0.2"))
        assertTrue(RelayHttpClient.isLoopbackOrAnyLocalHost("[::ffff:127.0.0.1]"))
        assertTrue(RelayHttpClient.isLoopbackOrAnyLocalHost("0:0:0:0:0:0:0:1"))
        assertTrue(RelayHttpClient.isLoopbackOrAnyLocalHost("sub.localhost"))
        assertFalse(RelayHttpClient.isLoopbackOrAnyLocalHost("api.github.com"))

        for (badUrl in listOf(
            "http://127.0.0.2:8765/run/test",
            "http://[::ffff:127.0.0.1]:8765/run/test",
            "http://[0:0:0:0:0:0:0:1]:8765/run/test"
        )) {
            var blocked = false
            try {
                RelayHttpClient.assertNotSelfWebhook(badUrl)
            } catch (_: SecurityException) {
                blocked = true
            }
            assertTrue("Expected SSRF block for $badUrl", blocked)
        }

        // WebDAV HTTPS-only guard
        CloudSyncManager.assertSafeWebDavUrl("https://dav.example.com/relay.enc")
        var cleartextBlocked = false
        try {
            CloudSyncManager.assertSafeWebDavUrl("http://dav.example.com/relay.enc")
        } catch (_: SecurityException) {
            cleartextBlocked = true
        }
        assertTrue("Cleartext WebDAV must be blocked", cleartextBlocked)
    }
}
