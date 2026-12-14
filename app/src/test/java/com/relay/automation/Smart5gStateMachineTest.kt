package com.relay.automation

import com.relay.automation.model.TriggerSpec
import com.relay.automation.model.Workflow
import com.relay.automation.model.WorkflowKind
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
    fun boostTo5gAfter5SecondsAndDropTo4gWhenIdle() = runBlocking {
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

        // Sustained > 4 Mbps for 4s -> still 4G_IDLE
        engine.onThroughputSample(6.2)
        now += 4_000L
        engine.onThroughputSample(5.8)
        assertEquals(NetMode.FOUR_G_IDLE, engine.netMode)
        assertFalse(monitor.registered)

        // Crosses 5s window -> enters 5G_BOOST and registers CellularValidationMonitor
        now += 1_000L
        engine.onThroughputSample(7.1)
        assertEquals(NetMode.FIVE_G_BOOST, engine.netMode)
        assertTrue(monitor.registered)
        assertEquals(listOf("ENABLE_5G:${Smart5gConfig.DEFAULT_5G_MASK}"), modem.calls)

        // Sustained < 1.5 Mbps for 10s -> drops to 4G_IDLE and unregisters monitor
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

        // Heavy download during 5-minute lock window -> must stay on 4G_IDLE
        engine.onThroughputSample(12.0)
        now += 10_000L
        engine.onThroughputSample(15.0)
        assertEquals(NetMode.FOUR_G_IDLE, engine.netMode)
        assertTrue(modem.calls.isEmpty())
        assertFalse(monitor.registered)

        // Advance past fiveg_lock_until -> heavy traffic boosts to 5G
        now = store.externalLockUntilMs + 1_000L
        engine.onThroughputSample(10.0)
        assertEquals(NetMode.FIVE_G_BOOST, engine.netMode)
        assertTrue(monitor.registered)
        assertEquals(listOf("ENABLE_5G:${Smart5gConfig.DEFAULT_5G_MASK}"), modem.calls)
    }

    @Test
    fun stallHealSucceedsWhenRevalidatedAfter6s() = runBlocking {
        var now = 3_000_000L
        val modem = FakeModemWriter()
        val monitor = FakeValidationMonitor(validatedNow = true)
        val store = FakeStateStore()
        val engine = Smart5gStateEngine(
            config = Smart5gConfig(healRecheckDelayMs = 6000L),
            modemWriter = modem,
            validationMonitor = monitor,
            stateStore = store,
            clockMs = { now },
            delayFn = { now += it }
        )

        // Enter 5G_BOOST
        engine.onThroughputSample(8.0)
        now += 5_000L
        engine.onThroughputSample(8.0)
        assertEquals(NetMode.FIVE_G_BOOST, engine.netMode)

        // Stall confirmed -> svc data cycle -> re-check after 6s succeeds
        val start = now
        engine.onValidationStallConfirmed()
        assertEquals(6000L, now - start)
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
    fun stallHealFailureDropsTo4gSetsPassiveLockAndExitsUnder10Seconds() = runBlocking {
        var now = 4_000_000L
        val modem = FakeModemWriter()
        val monitor = FakeValidationMonitor(validatedNow = false)
        val store = FakeStateStore()
        val engine = Smart5gStateEngine(
            config = Smart5gConfig(healRecheckDelayMs = 6000L, healLockDurationMs = 300_000L),
            modemWriter = modem,
            validationMonitor = monitor,
            stateStore = store,
            clockMs = { now },
            delayFn = { now += it }
        )

        // Enter 5G_BOOST
        engine.onThroughputSample(9.0)
        now += 5_000L
        engine.onThroughputSample(9.0)
        assertEquals(NetMode.FIVE_G_BOOST, engine.netMode)

        // Stall confirmed -> cycle data -> 6s later still not validated -> 4G_HEAL_LOCK -> 4G_IDLE immediately
        val healStart = now
        engine.onValidationStallConfirmed()
        val healElapsed = now - healStart
        assertTrue("Heal must complete under 10s, was ${healElapsed}ms", healElapsed < 10_000L)
        assertEquals(NetMode.FOUR_G_IDLE, engine.netMode)
        assertFalse(engine.isHealing)
        assertFalse(monitor.registered)
        assertEquals(now + 300_000L, engine.fivegLockUntilMs)
        assertEquals(
            listOf(
                "ENABLE_5G:${Smart5gConfig.DEFAULT_5G_MASK}",
                "CYCLE_DATA",
                "DROP_4G:01001111101111111111"
            ),
            modem.calls
        )

        // Subsequent >4 Mbps throughput on 4G must NOT crash-loop back to 5G before 5 minutes expire
        now += 10_000L
        engine.onThroughputSample(12.0)
        now += 6_000L
        engine.onThroughputSample(12.0)
        assertEquals(NetMode.FOUR_G_IDLE, engine.netMode)
        assertEquals(3, modem.calls.size)
    }

    @Test
    fun screenOffAndWifiConnectStopSamplerAndDropTo4g() = runBlocking {
        var now = 5_000_000L
        val modem = FakeModemWriter()
        val monitor = FakeValidationMonitor()
        val store = FakeStateStore()
        val engine = Smart5gStateEngine(
            config = Smart5gConfig(),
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

        // Screen OFF -> sampler stops, monitor unregisters, drops to 4G_IDLE
        engine.onScreenChanged(false)
        assertFalse(engine.shouldRunSampler())
        assertEquals(NetMode.FOUR_G_IDLE, engine.netMode)
        assertFalse(monitor.registered)
        assertEquals("DROP_4G:${Smart5gConfig.DEFAULT_4G_MASK}", modem.calls.last())

        // Screen ON + Wi-Fi ON -> sampler stays stopped
        engine.onScreenChanged(true)
        assertTrue(engine.shouldRunSampler())
        engine.onWifiChanged(true)
        assertFalse(engine.shouldRunSampler())

        // Wi-Fi OFF -> sampler can run again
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
            delayFn = { ms -> now += ms }
        )

        assertFalse(engine.shouldRunSampler())
        engine.onInitialize()
        assertEquals(NetMode.FIVE_G_BOOST, engine.netMode)
        assertTrue(monitor.registered)
        assertEquals(listOf("ENABLE_5G:11001111101111111111"), modem.calls)

        // Screen off should NOT drop to 4G when dropTo4gOnScreenOff = false
        engine.onScreenChanged(false)
        assertEquals(NetMode.FIVE_G_BOOST, engine.netMode)

        // Confirmed stall -> cycles data -> still invalid -> falls back to 4G for 5 min
        engine.onValidationStallConfirmed()
        assertEquals(NetMode.FOUR_G_IDLE, engine.netMode)
        assertEquals(now + 300_000L, engine.fivegLockUntilMs)
        assertTrue(modem.calls.contains("CYCLE_DATA"))
        assertTrue(modem.calls.contains("DROP_4G:01001111101111111111"))

        // After 5 min lock expires -> auto-restores 5G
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
            callStateProvider = { inCall }
        )
        inCall = false
        engine.onInitialize()
        assertEquals(NetMode.FIVE_G_BOOST, engine.netMode)

        inCall = true
        engine.onValidationStallConfirmed()
        assertEquals(NetMode.FIVE_G_BOOST, engine.netMode)
        assertFalse(modem.calls.contains("CYCLE_DATA"))
    }
}
