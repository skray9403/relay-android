package com.relay.automation

import com.relay.automation.model.TriggerSpec
import com.relay.automation.model.Workflow
import com.relay.automation.model.WorkflowKind
import com.relay.automation.service.ConnectivityProbe
import com.relay.automation.service.ModemWriter
import com.relay.automation.service.NetMode
import com.relay.automation.service.RelayForegroundService
import com.relay.automation.service.ShizukuModemWriter
import com.relay.automation.service.Smart5gConfig
import com.relay.automation.service.Smart5gMode
import com.relay.automation.service.Smart5gStateEngine
import com.relay.automation.service.Smart5gStateStore
import com.relay.automation.service.ValidationMonitor
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class Smart5gStateMachineTest {

    private class FakeModemWriter : ModemWriter {
        val calls = mutableListOf<String>()
        override suspend fun enable5g(mask5g: String) {
            calls.add("ENABLE_5G:$mask5g")
        }
        override suspend fun dropTo4g(mask4g: String) {
            calls.add("DROP_4G:$mask4g")
        }
        override suspend fun cycleMobileData() {
            calls.add("CYCLE_DATA")
        }
    }

    private class FakeValidationMonitor(var validatedNow: Boolean = true) : ValidationMonitor {
        var registered = false
        var registerCount = 0
        var unregisterCount = 0
        override fun register() {
            registered = true
            registerCount++
        }
        override fun unregister() {
            registered = false
            unregisterCount++
        }
        override fun isCellularValidatedNow(): Boolean = validatedNow
    }

    private class FakeStateStore(var externalLockUntilMs: Long = 0L) : Smart5gStateStore {
        var lastMode: NetMode = NetMode.FOUR_G_IDLE
        var lastLockUntilMs: Long = 0L
        var lastIsHealing: Boolean = false
        val events = mutableListOf<Triple<String, Boolean, String>>()

        override fun readLockUntilMs(): Long = externalLockUntilMs

        override fun writeState(netMode: NetMode, fivegLockUntilMs: Long, isHealing: Boolean) {
            lastMode = netMode
            lastLockUntilMs = fivegLockUntilMs
            lastIsHealing = isHealing
            externalLockUntilMs = fivegLockUntilMs
        }

        override fun recordEvent(triggerSource: String, success: Boolean, summary: String) {
            events.add(Triple(triggerSource, success, summary))
        }
    }

    @Test
    fun boostTo5gAfterWindowAndDropTo4gWhenIdle() = runBlocking {
        var now = 1_000_000L
        val modem = FakeModemWriter()
        val monitor = FakeValidationMonitor()
        val store = FakeStateStore()
        val engine = Smart5gStateEngine(
            config = Smart5gConfig(
                boostThresholdMbps = 4.0,
                boostWindowSeconds = 5,
                idleThresholdMbps = 1.5,
                idleWindowSeconds = 10
            ),
            modemWriter = modem,
            validationMonitor = monitor,
            stateStore = store,
            clockMs = { now },
            delayFn = { now += it }
        )

        engine.onThroughputSample(6.2)
        now += 4_000L
        engine.onThroughputSample(5.8)
        assertEquals(NetMode.FOUR_G_IDLE, engine.netMode)
        assertFalse(monitor.registered)

        now += 1_000L
        engine.onThroughputSample(7.1)
        assertEquals(NetMode.FIVE_G_BOOST, engine.netMode)
        assertTrue(monitor.registered)
        assertEquals(listOf("ENABLE_5G:${Smart5gConfig.DEFAULT_5G_MASK}"), modem.calls)

        now += 1_000L
        engine.onThroughputSample(0.4)
        now += 10_000L
        engine.onThroughputSample(0.2)
        assertEquals(NetMode.FOUR_G_IDLE, engine.netMode)
        assertFalse(monitor.registered)
        assertEquals(
            listOf("ENABLE_5G:${Smart5gConfig.DEFAULT_5G_MASK}", "DROP_4G:${Smart5gConfig.DEFAULT_4G_MASK}"),
            modem.calls
        )
    }

    @Test
    fun passiveLockUntilGatesBoostWithoutTimerAndResumesAfterExpiry() = runBlocking {
        var now = 2_000_000L
        val modem = FakeModemWriter()
        val monitor = FakeValidationMonitor()
        val store = FakeStateStore(externalLockUntilMs = now + 300_000L)
        val engine = Smart5gStateEngine(
            config = Smart5gConfig(boostThresholdMbps = 4.0, boostWindowSeconds = 5),
            modemWriter = modem,
            validationMonitor = monitor,
            stateStore = store,
            clockMs = { now },
            delayFn = { now += it }
        )

        engine.onThroughputSample(12.0)
        now += 10_000L
        engine.onThroughputSample(15.0)
        assertEquals(NetMode.FOUR_G_IDLE, engine.netMode)
        assertTrue(modem.calls.isEmpty())
        assertFalse(monitor.registered)

        now = store.externalLockUntilMs + 1_000L
        engine.onThroughputSample(10.0)
        assertEquals(NetMode.FIVE_G_BOOST, engine.netMode)
        assertTrue(monitor.registered)
        assertEquals(listOf("ENABLE_5G:${Smart5gConfig.DEFAULT_5G_MASK}"), modem.calls)
    }

    @Test
    fun conditionBasedHealRecheckReturnsEarlyWhenConnectivityRecovers() = runBlocking {
        var now = 3_000_000L
        val modem = FakeModemWriter()
        val monitor = FakeValidationMonitor(validatedNow = false)
        val store = FakeStateStore()
        var probeCalls = 0
        val probe = ConnectivityProbe {
            probeCalls++
            // Simulate connectivity returning on 3rd check (~6s into a 20s max window)
            probeCalls >= 3
        }
        val engine = Smart5gStateEngine(
            config = Smart5gConfig(
                boostThresholdMbps = 4.0,
                boostWindowSeconds = 5,
                healRecheckDelayMs = 20_000L
            ),
            modemWriter = modem,
            validationMonitor = monitor,
            stateStore = store,
            clockMs = { now },
            delayFn = { now += it },
            connectivityProbe = probe,
            postSwitchGraceMs = 0L
        )

        engine.onThroughputSample(8.0)
        now += 5_000L
        engine.onThroughputSample(8.0)
        assertEquals(NetMode.FIVE_G_BOOST, engine.netMode)

        val start = now
        engine.onValidationStallConfirmed()
        val elapsed = now - start
        assertTrue("Expected early return before 20s, was ${elapsed}ms", elapsed in 3000L..10_000L)
        assertEquals(NetMode.FIVE_G_BOOST, engine.netMode)
        assertFalse(engine.isHealing)
        assertEquals(0L, engine.fivegLockUntilMs)
        assertTrue(monitor.registered)
        assertEquals(
            listOf("ENABLE_5G:${Smart5gConfig.DEFAULT_5G_MASK}", "CYCLE_DATA"),
            modem.calls
        )
    }

    @Test
    fun postSwitchGracePeriodIgnoresPrematureStallAfterEnable5g() = runBlocking {
        var now = 3_500_000L
        val modem = FakeModemWriter()
        val monitor = FakeValidationMonitor(validatedNow = false)
        val store = FakeStateStore()
        val engine = Smart5gStateEngine(
            config = Smart5gConfig(mode = Smart5gMode.WATCHDOG_5G_FIRST, healRecheckDelayMs = 6000L),
            modemWriter = modem,
            validationMonitor = monitor,
            stateStore = store,
            clockMs = { now },
            delayFn = { now += it },
            postSwitchGraceMs = 20_000L
        )

        engine.onInitialize()
        assertEquals(NetMode.FIVE_G_BOOST, engine.netMode)

        // 5 seconds after enabling 5G -> inside 20s grace period -> must NOT cycle data or drop to 4G
        now += 5_000L
        engine.onValidationStallConfirmed()
        assertEquals(NetMode.FIVE_G_BOOST, engine.netMode)
        assertEquals(listOf("ENABLE_5G:${Smart5gConfig.DEFAULT_5G_MASK}"), modem.calls)

        // Past 20s grace period -> real stall triggers heal and 4G fallback
        now += 16_000L
        engine.onValidationStallConfirmed()
        assertEquals(NetMode.FOUR_G_IDLE, engine.netMode)
        assertTrue(modem.calls.contains("CYCLE_DATA"))
        assertTrue(modem.calls.contains("DROP_4G:${Smart5gConfig.DEFAULT_4G_MASK}"))
    }

    @Test
    fun consecutiveStallsApplyExponentialBackoffAndResetAfterHealthyWindow() = runBlocking {
        var now = 4_000_000L
        val modem = FakeModemWriter()
        val monitor = FakeValidationMonitor(validatedNow = false)
        val store = FakeStateStore()
        val engine = Smart5gStateEngine(
            config = Smart5gConfig(
                mode = Smart5gMode.WATCHDOG_5G_FIRST,
                healRecheckDelayMs = 6000L,
                healLockDurationMs = 300_000L
            ),
            modemWriter = modem,
            validationMonitor = monitor,
            stateStore = store,
            clockMs = { now },
            delayFn = { now += it },
            postSwitchGraceMs = 0L
        )

        engine.onInitialize()

        // 1st stall -> 5m (300_000ms)
        engine.onValidationStallConfirmed()
        assertEquals(1, engine.consecutiveStalls)
        assertEquals(now + 300_000L, engine.fivegLockUntilMs)

        // Restore after 5m, stall again after 2m -> 2nd stall -> 15m (900_000ms)
        now = engine.fivegLockUntilMs + 1_000L
        engine.onHealLockExpired()
        assertEquals(NetMode.FIVE_G_BOOST, engine.netMode)
        now += 120_000L
        engine.onValidationStallConfirmed()
        assertEquals(2, engine.consecutiveStalls)
        assertEquals(now + 900_000L, engine.fivegLockUntilMs)

        // Restore after 15m, stall again after 2m -> 3rd stall -> 30m (1_800_000ms)
        now = engine.fivegLockUntilMs + 1_000L
        engine.onHealLockExpired()
        now += 120_000L
        engine.onValidationStallConfirmed()
        assertEquals(3, engine.consecutiveStalls)
        assertEquals(now + 1_800_000L, engine.fivegLockUntilMs)

        // Restore after 30m, stay healthy for 11m (>10m), then stall -> resets back to streak #1 (5m)
        now = engine.fivegLockUntilMs + 1_000L
        engine.onHealLockExpired()
        now += 660_000L
        engine.onValidationStallConfirmed()
        assertEquals(1, engine.consecutiveStalls)
        assertEquals(now + 300_000L, engine.fivegLockUntilMs)
    }

    @Test
    fun silentStallTriggersHealWhenProbeFails() = runBlocking {
        var now = 4_500_000L
        val modem = FakeModemWriter()
        val monitor = FakeValidationMonitor(validatedNow = false)
        val store = FakeStateStore()
        val engine = Smart5gStateEngine(
            config = Smart5gConfig(
                mode = Smart5gMode.WATCHDOG_5G_FIRST,
                healRecheckDelayMs = 6000L,
                healLockDurationMs = 300_000L
            ),
            modemWriter = modem,
            validationMonitor = monitor,
            stateStore = store,
            clockMs = { now },
            delayFn = { now += it },
            connectivityProbe = ConnectivityProbe { false },
            postSwitchGraceMs = 20_000L
        )

        engine.onInitialize()
        now += 25_000L // past grace period

        // 4 consecutive samples of TX >= 1024B with 0 RX bytes -> probe fails -> triggers heal & 4G lock
        repeat(3) {
            engine.onSilentTrafficSample(deltaTxBytes = 2048L, deltaRxBytes = 0L)
            assertEquals(NetMode.FIVE_G_BOOST, engine.netMode)
        }
        engine.onSilentTrafficSample(deltaTxBytes = 2048L, deltaRxBytes = 0L)
        assertEquals(NetMode.FOUR_G_IDLE, engine.netMode)
        assertTrue(modem.calls.contains("CYCLE_DATA"))
        assertTrue(modem.calls.contains("DROP_4G:${Smart5gConfig.DEFAULT_4G_MASK}"))
    }

    @Test
    fun screenOffAndWifiConnectStopSamplerAndDropTo4g() = runBlocking {
        var now = 5_000_000L
        val modem = FakeModemWriter()
        val monitor = FakeValidationMonitor()
        val store = FakeStateStore()
        val engine = Smart5gStateEngine(
            config = Smart5gConfig(boostThresholdMbps = 4.0, boostWindowSeconds = 5),
            modemWriter = modem,
            validationMonitor = monitor,
            stateStore = store,
            clockMs = { now },
            delayFn = { now += it }
        )

        assertTrue(engine.shouldRunSampler())
        engine.onThroughputSample(8.0)
        now += 5_000L
        engine.onThroughputSample(8.0)
        assertEquals(NetMode.FIVE_G_BOOST, engine.netMode)

        engine.onScreenChanged(false)
        assertFalse(engine.shouldRunSampler())
        assertEquals(NetMode.FOUR_G_IDLE, engine.netMode)
        assertFalse(monitor.registered)
        assertEquals("DROP_4G:${Smart5gConfig.DEFAULT_4G_MASK}", modem.calls.last())

        engine.onScreenChanged(true)
        assertTrue(engine.shouldRunSampler())
        engine.onWifiChanged(true)
        assertFalse(engine.shouldRunSampler())

        engine.onWifiChanged(false)
        assertTrue(engine.shouldRunSampler())
    }

    @Test
    fun modemCommandFormattingAndTriggerSerialization() {
        assertEquals(
            "cmd phone set-allowed-network-types-for-users -s 0 01001111101111111111",
            ShizukuModemWriter.buildSetNetworkCommand("01001111101111111111", 0)
        )
        assertEquals(
            "cmd phone set-allowed-network-types-for-users 11001111101111111111",
            ShizukuModemWriter.buildSetNetworkCommand("11001111101111111111", -1)
        )

        val wf = Workflow(
            id = "wf_5g",
            name = "Smart 5G",
            kind = WorkflowKind.RULE,
            enabled = true,
            triggers = listOf(TriggerSpec.Smart5gBoost())
        )
        assertTrue(RelayForegroundService.needsLiveForegroundService(listOf(wf)))

        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val encoded = json.encodeToString(wf)
        val decoded = json.decodeFromString<Workflow>(encoded)
        assertTrue(decoded.triggers.first() is TriggerSpec.Smart5gBoost)
    }

    @Test
    fun watchdog5gFirstEnables5gHealsFallsBackTo4gAndAutoRestores5g() = runBlocking {
        var now = 5_000_000L
        val modem = FakeModemWriter()
        val monitor = FakeValidationMonitor(validatedNow = false)
        val store = FakeStateStore()
        val engine = Smart5gStateEngine(
            config = Smart5gConfig(
                mode = Smart5gMode.WATCHDOG_5G_FIRST,
                healRecheckDelayMs = 6000L,
                healLockDurationMs = 300_000L,
                refreshDataOnStall = true,
                fallbackTo4gOnStall = true,
                autoRestore5gAfterLock = true,
                dropTo4gOnScreenOff = false
            ),
            modemWriter = modem,
            validationMonitor = monitor,
            stateStore = store,
            clockMs = { now },
            delayFn = { ms -> now += ms },
            postSwitchGraceMs = 0L
        )

        assertFalse(engine.shouldRunSampler())
        assertTrue(engine.shouldRunSilentMonitor())
        engine.onInitialize()
        assertEquals(NetMode.FIVE_G_BOOST, engine.netMode)
        assertTrue(monitor.registered)
        assertEquals(listOf("ENABLE_5G:11001111101111111111"), modem.calls)

        engine.onScreenChanged(false)
        assertEquals(NetMode.FIVE_G_BOOST, engine.netMode)
        assertFalse(engine.shouldRunSilentMonitor())

        engine.onValidationStallConfirmed()
        assertEquals(NetMode.FOUR_G_IDLE, engine.netMode)
        assertEquals(now + 300_000L, engine.fivegLockUntilMs)
        assertTrue(modem.calls.contains("CYCLE_DATA"))
        assertTrue(modem.calls.contains("DROP_4G:01001111101111111111"))

        now += 300_000L
        engine.onHealLockExpired()
        assertEquals(NetMode.FIVE_G_BOOST, engine.netMode)
        assertEquals(0L, engine.fivegLockUntilMs)
    }

    @Test
    fun pauseDuringCallPreventsStallHeal() = runBlocking {
        var inCall = true
        val modem = FakeModemWriter()
        val monitor = FakeValidationMonitor(validatedNow = false)
        val store = FakeStateStore()
        val engine = Smart5gStateEngine(
            config = Smart5gConfig(mode = Smart5gMode.WATCHDOG_5G_FIRST, pauseDuringCall = true),
            modemWriter = modem,
            validationMonitor = monitor,
            stateStore = store,
            callStateProvider = { inCall },
            postSwitchGraceMs = 0L
        )
        inCall = false
        engine.onInitialize()
        assertEquals(NetMode.FIVE_G_BOOST, engine.netMode)

        inCall = true
        engine.onValidationStallConfirmed()
        assertEquals(NetMode.FIVE_G_BOOST, engine.netMode)
        assertFalse(modem.calls.contains("CYCLE_DATA"))
    }

    @Test
    fun smartBoostEnforces4gOnInitializeOnce() = runBlocking {
        val modem = FakeModemWriter()
        val monitor = FakeValidationMonitor()
        val store = FakeStateStore()
        val engine = Smart5gStateEngine(
            config = Smart5gConfig(mode = Smart5gMode.SMART_BOOST),
            modemWriter = modem,
            validationMonitor = monitor,
            stateStore = store
        )

        engine.onInitialize()
        engine.onInitialize() // idempotent on second call
        assertEquals(NetMode.FOUR_G_IDLE, engine.netMode)
        assertEquals(listOf("DROP_4G:${Smart5gConfig.DEFAULT_4G_MASK}"), modem.calls)
    }
}
