package com.relay.automation

import android.content.Context
import com.relay.automation.data.CloudSyncManager
import com.relay.automation.engine.ExecutionContext
import com.relay.automation.engine.ExpressionResolver
import com.relay.automation.model.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy

class RelayCoreUnitTests {
    private val dummyContext: Context = Proxy.newProxyInstance(
        Context::class.java.classLoader,
        arrayOf(Context::class.java)
    ) { _, _, _ -> null } as Context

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

        assertEquals("world/alex/example.com/42/hello",
            ExpressionResolver.resolve("@prev/%local_missing%user/%api_host/@step1/%input", ctx)
                .replace("%local_missing", "")
        )
        assertEquals(
            "world / alex / example.com / 42 / hello",
            ExpressionResolver.resolve("@prev / %user / %api_host / @step1 / %input", ctx)
        )
        assertEquals(14.0, ExpressionResolver.evalMath("2 + 3 * 4"), 0.0001)
        assertEquals(20.0, ExpressionResolver.evalMath("(2 + 3) * 4"), 0.0001)
        assertTrue(ExpressionResolver.compare("Relay v2.1.1", "contains", "2.1"))
        assertTrue(ExpressionResolver.compare("100", "gt", "25"))
        assertFalse(ExpressionResolver.compare("abc", "regex", "^[0-9]+$"))
    }

    @Test
    fun cloudSync_encryptDecryptRoundTripAndWrongPassphraseFails() {
        val sample = """{"workflows":[{"id":"w1","name":"Test"}]}"""
        val envelope = CloudSyncManager.encryptToEnvelope(sample, "correct-horse-battery")
        assertFalse(envelope.contains("Test"))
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
    fun workflowJson_roundTripsAllTriggerConstraintAndActionTypes() {
        val wf = Workflow(
            id = "wf_test_roundtrip",
            name = "Full Matrix",
            kind = WorkflowKind.RULE,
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
        assertEquals(wf.triggers.size, decoded.triggers.size)
        assertEquals(wf.constraints.size, decoded.constraints.size)
        assertEquals(wf.actions.size, decoded.actions.size)
        assertEquals(wf.exitActions.size, decoded.exitActions.size)
    }
}
