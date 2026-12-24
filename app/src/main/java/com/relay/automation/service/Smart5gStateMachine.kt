package com.relay.automation.service

import android.content.Context
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.TrafficStats
import android.os.PowerManager
import android.telephony.SubscriptionManager
import com.relay.automation.RelayApplication
import com.relay.automation.backend.ShizukuBackend
import com.relay.automation.model.ExecutionLog
import com.relay.automation.model.TriggerSpec
import com.relay.automation.model.Workflow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import rikka.shizuku.Shizuku
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

enum class NetMode(val wireName: String) {
    FOUR_G_IDLE("4G_IDLE"),
    FIVE_G_BOOST("5G_BOOST"),
    FOUR_G_HEAL_LOCK("4G_HEAL_LOCK")
}

enum class Smart5gMode(val wireName: String) {
    SMART_BOOST("SMART_BOOST"),
    WATCHDOG_5G_FIRST("WATCHDOG_5G_FIRST");

    companion object {
        fun fromWire(value: String?): Smart5gMode =
            if (value == WATCHDOG_5G_FIRST.wireName) WATCHDOG_5G_FIRST else SMART_BOOST
    }
}

data class Smart5gConfig(
    val mode: Smart5gMode = Smart5gMode.SMART_BOOST,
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
    val mask4g: String = DEFAULT_4G_MASK,
    val mask5g: String = DEFAULT_5G_MASK
) {
    companion object {
        const val DEFAULT_4G_MASK = "01001111101111111111"
        const val DEFAULT_5G_MASK = "11001111101111111111"
        const val POST_SWITCH_GRACE_MS = 20_000L
        const val HEALTHY_RESET_MS = 600_000L
        const val RECHECK_POLL_INTERVAL_MS = 1500L
        const val MAX_BACKOFF_LOCK_MS = 1_800_000L
        const val SILENT_STALL_STREAK_THRESHOLD = 4

        fun fromTrigger(t: TriggerSpec.Smart5gBoost): Smart5gConfig = Smart5gConfig(
            mode = Smart5gMode.fromWire(t.mode),
            boostThresholdMbps = t.boostThresholdMbps.coerceAtLeast(0.1),
            boostWindowSeconds = t.boostWindowSeconds.coerceIn(1, 300),
            idleThresholdMbps = t.idleThresholdMbps.coerceAtLeast(0.0),
            idleWindowSeconds = t.idleWindowSeconds.coerceIn(1, 600),
            stallDebounceMs = t.stallDebounceMs.coerceIn(500L, 30_000L),
            healRecheckDelayMs = t.healRecheckDelayMs.coerceIn(1000L, 45_000L),
            healLockDurationMs = t.healLockDurationMs.coerceIn(10_000L, 3_600_000L),
            refreshDataOnStall = t.refreshDataOnStall,
            fallbackTo4gOnStall = t.fallbackTo4gOnStall,
            autoRestore5gAfterLock = t.autoRestore5gAfterLock,
            pauseDuringCall = t.pauseDuringCall,
            dropTo4gOnScreenOff = t.dropTo4gOnScreenOff,
            dropTo4gOnWifi = t.dropTo4gOnWifi,
            mask4g = t.mask4g.ifBlank { DEFAULT_4G_MASK },
            mask5g = t.mask5g.ifBlank { DEFAULT_5G_MASK }
        )
    }
}

interface ModemWriter {
    suspend fun enable5g(mask5g: String)
    suspend fun dropTo4g(mask4g: String)
    suspend fun cycleMobileData()
}

interface ValidationMonitor {
    fun register()
    fun unregister()
    fun isCellularValidatedNow(): Boolean
}

interface Smart5gStateStore {
    fun readLockUntilMs(): Long
    fun writeState(netMode: NetMode, fivegLockUntilMs: Long, isHealing: Boolean)
    fun recordEvent(triggerSource: String, success: Boolean, summary: String)
}

fun interface CallStateProvider {
    fun isCallActive(): Boolean
}

fun interface ConnectivityProbe {
    suspend fun isInternetReachable(): Boolean
}

/**
 * Single-writer Shizuku shell adapter for `cmd phone`.
 * Dynamically resolves the active data SIM slot ID so dual-SIM / eSIM setups
 * always target the active data subscription.
 */
class ShizukuModemWriter : ModemWriter {
    private val modemMutex = Mutex()

    override suspend fun enable5g(mask5g: String) {
        modemMutex.withLock {
            val slot = resolveActiveDataSlotId().let { if (it >= 0) it else 0 }
            val cmd = buildSetNetworkCommand(mask5g, slot)
            val out = ShizukuBackend.runPrivilegedShell(cmd)
            if (out.contains("failed", ignoreCase = true) || out.contains("No valid subscription", ignoreCase = true)) {
                throw IllegalStateException("cmd phone failed: $out")
            }
        }
    }

    override suspend fun dropTo4g(mask4g: String) {
        modemMutex.withLock {
            val slot = resolveActiveDataSlotId().let { if (it >= 0) it else 0 }
            val cmd = buildSetNetworkCommand(mask4g, slot)
            val out = ShizukuBackend.runPrivilegedShell(cmd)
            if (out.contains("failed", ignoreCase = true) || out.contains("No valid subscription", ignoreCase = true)) {
                throw IllegalStateException("cmd phone failed: $out")
            }
        }
    }

    override suspend fun cycleMobileData() {
        modemMutex.withLock {
            ShizukuBackend.runPrivilegedShell("cmd phone data disable && sleep 2 && cmd phone data enable")
        }
    }

    companion object {
        fun resolveActiveDataSlotId(): Int {
            val subId = runCatching { SubscriptionManager.getDefaultDataSubscriptionId() }
                .getOrDefault(SubscriptionManager.INVALID_SUBSCRIPTION_ID)
            if (subId != SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
                val slot = runCatching { SubscriptionManager.getSlotIndex(subId) }.getOrDefault(-1)
                if (slot >= 0) return slot
            }
            return -1
        }

        fun buildSetNetworkCommand(mask: String, slotId: Int): String =
            if (slotId >= 0) {
                "cmd phone set-allowed-network-types-for-users -s $slotId $mask"
            } else {
                "cmd phone set-allowed-network-types-for-users $mask"
            }
    }
}

/**
 * Reactive ConnectivityManager.NetworkCallback bound strictly to 5G_BOOST.
 * Observes NET_CAPABILITY_VALIDATED on physical TRANSPORT_CELLULAR (excludes
 * TRANSPORT_VPN by default via NetworkRequest.Builder) with zero polling.
 */
class CellularValidationMonitor(
    context: Context,
    private val scope: CoroutineScope,
    private val debounceMs: () -> Long,
    private val graceMs: () -> Long = { Smart5gConfig.POST_SWITCH_GRACE_MS },
    private val onStallConfirmed: () -> Unit
) : ValidationMonitor {
    private val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    @Volatile private var callback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var activeCellularNetwork: Network? = null
    @Volatile private var lastValidated: Boolean? = null
    private var debounceJob: Job? = null

    fun getActiveCellularNetwork(): Network? = activeCellularNetwork

    @Synchronized
    override fun register() {
        if (callback != null) return
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()

        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                activeCellularNetwork = network
                val validated = runCatching {
                    cm.getNetworkCapabilities(network)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
                }.getOrDefault(false)
                if (validated) {
                    debounceJob?.cancel()
                    debounceJob = null
                    lastValidated = true
                }
            }

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) return
                if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) return
                activeCellularNetwork = network

                val isValidated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                if (isValidated) {
                    debounceJob?.cancel()
                    debounceJob = null
                    lastValidated = true
                } else {
                    val wasValidated = lastValidated == true
                    lastValidated = false
                    if (wasValidated) {
                        scheduleStallDebounce(debounceMs())
                    }
                }
            }

            override fun onLost(network: Network) {
                if (activeCellularNetwork == network) {
                    activeCellularNetwork = null
                }
                lastValidated = false
                scheduleStallDebounce(debounceMs())
            }
        }

        val currentlyValidated = isCellularValidatedNow()
        lastValidated = if (currentlyValidated) true else false
        callback = cb
        runCatching { cm.registerNetworkCallback(request, cb) }
        if (!currentlyValidated) {
            // Respect post-switch grace window on initial registration right after enabling 5G
            scheduleStallDebounce(maxOf(debounceMs(), graceMs()))
        }
    }

    @Synchronized
    private fun scheduleStallDebounce(waitMs: Long) {
        if (callback == null || debounceJob?.isActive == true) return
        debounceJob = scope.launch {
            delay(waitMs)
            if (callback == null) return@launch
            if (!isCellularValidatedNow()) {
                onStallConfirmed()
            }
        }
    }

    @Synchronized
    override fun unregister() {
        debounceJob?.cancel()
        debounceJob = null
        lastValidated = null
        activeCellularNetwork = null
        callback?.let { cb ->
            runCatching { cm.unregisterNetworkCallback(cb) }
        }
        callback = null
    }

    override fun isCellularValidatedNow(): Boolean {
        val tracked = activeCellularNetwork
        if (tracked != null) {
            val caps = runCatching { cm.getNetworkCapabilities(tracked) }.getOrNull()
            if (caps != null &&
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            ) {
                return true
            }
        }
        val active = runCatching { cm.activeNetwork }.getOrNull()
        if (active != null) {
            val caps = runCatching { cm.getNetworkCapabilities(active) }.getOrNull()
            if (caps != null &&
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            ) {
                activeCellularNetwork = active
                return true
            }
        }
        return false
    }
}

/**
 * Unified single-writer 4G/5G throughput boost and stall-healing state machine.
 * Supports both SMART_BOOST (4G idle -> 5G boost on traffic) and WATCHDOG_5G_FIRST
 * (5G always-on -> data refresh / 4G fallback with exponential backoff -> auto-restore 5G).
 */
class Smart5gStateEngine(
    @Volatile var config: Smart5gConfig,
    private val modemWriter: ModemWriter,
    private val validationMonitor: ValidationMonitor,
    private val stateStore: Smart5gStateStore,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val delayFn: suspend (Long) -> Unit = { delay(it) },
    initialScreenOn: Boolean = true,
    initialWifiConnected: Boolean = false,
    private val callStateProvider: CallStateProvider = CallStateProvider { false },
    private val connectivityProbe: ConnectivityProbe = ConnectivityProbe { false },
    private val postSwitchGraceMs: Long = Smart5gConfig.POST_SWITCH_GRACE_MS
) {
    private val stateMutex = Mutex()

    @Volatile var netMode: NetMode = NetMode.FOUR_G_IDLE
        private set
    @Volatile var fivegLockUntilMs: Long = stateStore.readLockUntilMs()
        private set
    @Volatile var isHealing: Boolean = false
        private set
    @Volatile var screenOn: Boolean = initialScreenOn
        private set
    @Volatile var wifiConnected: Boolean = initialWifiConnected
        private set
    @Volatile var consecutiveStalls: Int = 0
        private set

    private var boostAboveSinceMs: Long? = null
    private var idleBelowSinceMs: Long? = null
    private var last5gEnabledAtMs: Long = 0L
    private var silentStallStreak: Int = 0
    private var smartBoostInitialized: Boolean = false

    fun shouldRunSampler(): Boolean =
        config.mode == Smart5gMode.SMART_BOOST && screenOn && !wifiConnected

    fun shouldRunSilentMonitor(): Boolean =
        config.mode == Smart5gMode.WATCHDOG_5G_FIRST && screenOn && !wifiConnected

    private fun environmentAllows5gLocked(): Boolean {
        if (wifiConnected && config.dropTo4gOnWifi) return false
        if (!screenOn && config.dropTo4gOnScreenOff) return false
        return true
    }

    private fun isCallBlocked(): Boolean =
        config.pauseDuringCall && runCatching { callStateProvider.isCallActive() }.getOrDefault(false)

    private fun computeBackoffLockMs(baseLockMs: Long, streak: Int): Long {
        val multiplier = when {
            streak <= 1 -> 1L
            streak == 2 -> 3L
            else -> 6L
        }
        val cap = maxOf(baseLockMs, Smart5gConfig.MAX_BACKOFF_LOCK_MS)
        return (baseLockMs * multiplier).coerceAtMost(cap)
    }

    suspend fun onInitialize() {
        stateMutex.withLock {
            if (config.mode == Smart5gMode.SMART_BOOST) {
                if (smartBoostInitialized || isHealing || netMode != NetMode.FOUR_G_IDLE) return
                if (isCallBlocked()) return
                val res = runCatching { modemWriter.dropTo4g(config.mask4g) }
                if (res.isSuccess) {
                    smartBoostInitialized = true
                    stateStore.writeState(NetMode.FOUR_G_IDLE, fivegLockUntilMs, false)
                    stateStore.recordEvent(
                        "Smart 5G Boost Active",
                        true,
                        "SMART_BOOST set modem to 4G idle (${config.mask4g})"
                    )
                } else {
                    stateStore.recordEvent(
                        "Smart 5G Boost Active",
                        false,
                        "Failed to set 4G idle on startup: ${res.exceptionOrNull()?.message ?: "unknown error"}"
                    )
                }
                return
            }
            if (config.mode != Smart5gMode.WATCHDOG_5G_FIRST) return
            if (!environmentAllows5gLocked() || isHealing) return
            val now = clockMs()
            if (now < fivegLockUntilMs) return
            if (isCallBlocked()) return

            if (netMode != NetMode.FIVE_G_BOOST) {
                val res = runCatching { modemWriter.enable5g(config.mask5g) }
                if (res.isSuccess) {
                    netMode = NetMode.FIVE_G_BOOST
                    last5gEnabledAtMs = now
                    silentStallStreak = 0
                    validationMonitor.register()
                    stateStore.writeState(netMode, fivegLockUntilMs, isHealing)
                    stateStore.recordEvent(
                        "5G Watchdog Active",
                        true,
                        "WATCHDOG_5G_FIRST enabled 5G (${config.mask5g})"
                    )
                } else {
                    stateStore.recordEvent(
                        "5G Watchdog Active",
                        false,
                        "Failed to enable 5G: ${res.exceptionOrNull()?.message ?: "unknown error"}"
                    )
                }
            }
        }
    }

    suspend fun onHealLockExpired() {
        stateMutex.withLock {
            if (config.mode != Smart5gMode.WATCHDOG_5G_FIRST || !config.autoRestore5gAfterLock) return
            if (!environmentAllows5gLocked() || isHealing) return
            val now = clockMs()
            if (now < fivegLockUntilMs) return
            if (isCallBlocked()) return

            fivegLockUntilMs = 0L
            if (netMode != NetMode.FIVE_G_BOOST) {
                val res = runCatching { modemWriter.enable5g(config.mask5g) }
                if (res.isSuccess) {
                    netMode = NetMode.FIVE_G_BOOST
                    last5gEnabledAtMs = now
                    silentStallStreak = 0
                    validationMonitor.register()
                    stateStore.writeState(netMode, 0L, false)
                    stateStore.recordEvent(
                        "5G Watchdog Restored",
                        true,
                        "4G fallback lock expired; restored 5G (${config.mask5g})"
                    )
                } else {
                    stateStore.recordEvent(
                        "5G Watchdog Restored",
                        false,
                        "Failed to restore 5G after 4G lock via Shizuku cmd phone"
                    )
                }
            }
        }
    }

    suspend fun onThroughputSample(mbps: Double) {
        stateMutex.withLock {
            if (config.mode != Smart5gMode.SMART_BOOST || !screenOn || wifiConnected || isHealing) {
                boostAboveSinceMs = null
                idleBelowSinceMs = null
                return
            }

            val now = clockMs()
            val externalLock = stateStore.readLockUntilMs()
            if (externalLock > fivegLockUntilMs) {
                fivegLockUntilMs = externalLock
            } else if (externalLock == 0L && fivegLockUntilMs > 0L && now >= fivegLockUntilMs) {
                fivegLockUntilMs = 0L
            }

            when (netMode) {
                NetMode.FOUR_G_IDLE -> {
                    idleBelowSinceMs = null
                    if (mbps > config.boostThresholdMbps) {
                        val startedAt = boostAboveSinceMs ?: now.also { boostAboveSinceMs = it }
                        val sustainedMs = now - startedAt
                        val lockReady = now >= fivegLockUntilMs
                        if (sustainedMs >= config.boostWindowSeconds * 1000L && lockReady) {
                            boostAboveSinceMs = null
                            if (isCallBlocked()) {
                                stateStore.recordEvent(
                                    "Smart 5G Boost",
                                    true,
                                    "Skipped 5G boost (active phone call)"
                                )
                                return
                            }
                            val ok = runCatching { modemWriter.enable5g(config.mask5g) }.isSuccess
                            if (ok) {
                                netMode = NetMode.FIVE_G_BOOST
                                last5gEnabledAtMs = now
                                silentStallStreak = 0
                                validationMonitor.register()
                                stateStore.writeState(netMode, fivegLockUntilMs, isHealing)
                                stateStore.recordEvent(
                                    "Smart 5G Boost",
                                    true,
                                    String.format(
                                        Locale.US,
                                        "4G_IDLE -> 5G_BOOST (%.2f Mbps > %.1f Mbps for %ds)",
                                        mbps, config.boostThresholdMbps, config.boostWindowSeconds
                                    )
                                )
                            } else {
                                stateStore.recordEvent(
                                    "Smart 5G Boost",
                                    false,
                                    "Failed to enable 5G via Shizuku cmd phone"
                                )
                            }
                        }
                    } else {
                        boostAboveSinceMs = null
                    }
                }

                NetMode.FIVE_G_BOOST -> {
                    boostAboveSinceMs = null
                    if (mbps < config.idleThresholdMbps) {
                        val startedAt = idleBelowSinceMs ?: now.also { idleBelowSinceMs = it }
                        val sustainedMs = now - startedAt
                        if (sustainedMs >= config.idleWindowSeconds * 1000L) {
                            idleBelowSinceMs = null
                            if (isCallBlocked()) {
                                stateStore.recordEvent(
                                    "Smart 5G Idle Drop",
                                    true,
                                    "Skipped 4G idle drop (active phone call)"
                                )
                                return
                            }
                            validationMonitor.unregister()
                            val ok = runCatching { modemWriter.dropTo4g(config.mask4g) }.isSuccess
                            netMode = NetMode.FOUR_G_IDLE
                            silentStallStreak = 0
                            stateStore.writeState(netMode, fivegLockUntilMs, isHealing)
                            stateStore.recordEvent(
                                "Smart 5G Idle Drop",
                                ok,
                                String.format(
                                    Locale.US,
                                    "5G_BOOST -> 4G_IDLE (%.2f Mbps < %.1f Mbps for %ds)",
                                    mbps, config.idleThresholdMbps, config.idleWindowSeconds
                                )
                            )
                        }
                    } else {
                        idleBelowSinceMs = null
                    }
                }

                NetMode.FOUR_G_HEAL_LOCK -> {
                    boostAboveSinceMs = null
                    idleBelowSinceMs = null
                }
            }
        }
    }

    /**
     * Detects silent 5G dead-air blackholes (TX packets sent, 0 RX bytes received)
     * while the screen is on and Android still wrongly reports NET_CAPABILITY_VALIDATED.
     */
    suspend fun onSilentTrafficSample(deltaTxBytes: Long, deltaRxBytes: Long) {
        val shouldProbe = stateMutex.withLock {
            if (netMode != NetMode.FIVE_G_BOOST || !screenOn || wifiConnected || isHealing || isCallBlocked()) {
                silentStallStreak = 0
                return
            }
            val now = clockMs()
            if (postSwitchGraceMs > 0L && last5gEnabledAtMs > 0L && (now - last5gEnabledAtMs) < postSwitchGraceMs) {
                silentStallStreak = 0
                return
            }
            if (deltaRxBytes > 0L) {
                silentStallStreak = 0
                return
            }
            if (deltaTxBytes >= 1024L && deltaRxBytes == 0L) {
                silentStallStreak++
                if (silentStallStreak >= Smart5gConfig.SILENT_STALL_STREAK_THRESHOLD) {
                    silentStallStreak = 0
                    true
                } else {
                    false
                }
            } else {
                false
            }
        }

        if (shouldProbe) {
            val reachable = runCatching { connectivityProbe.isInternetReachable() }.getOrDefault(true)
            if (!reachable) {
                onValidationStallConfirmed(bypassGrace = true)
            }
        }
    }

    /**
     * Triggered by CellularValidationMonitor after NET_CAPABILITY_VALIDATED drops
     * true -> false for the debounce window while in 5G_BOOST, or by silent-stall probe.
     */
    suspend fun onValidationStallConfirmed(bypassGrace: Boolean = false) {
        val healStartMs: Long
        stateMutex.withLock {
            if (netMode != NetMode.FIVE_G_BOOST || isHealing || !environmentAllows5gLocked()) {
                return
            }
            val now = clockMs()
            if (!bypassGrace && postSwitchGraceMs > 0L && last5gEnabledAtMs > 0L && (now - last5gEnabledAtMs) < postSwitchGraceMs) {
                return
            }
            if (isCallBlocked()) {
                stateStore.recordEvent(
                    "5G Stall Skipped",
                    true,
                    "Skipped data refresh / 4G fallback during active phone call"
                )
                return
            }
            // If 5G stayed healthy for 10+ minutes before this drop, reset backoff streak
            if (last5gEnabledAtMs > 0L && (now - last5gEnabledAtMs) >= Smart5gConfig.HEALTHY_RESET_MS) {
                consecutiveStalls = 0
            }
            isHealing = true
            boostAboveSinceMs = null
            idleBelowSinceMs = null
            silentStallStreak = 0
            healStartMs = now
            stateStore.writeState(netMode, fivegLockUntilMs, true)
        }

        try {
            var revalidated = false
            if (config.refreshDataOnStall) {
                runCatching { modemWriter.cycleMobileData() }

                // Condition-based wait up to healRecheckDelayMs, returning early once connectivity recovers
                val maxWait = config.healRecheckDelayMs
                val initialSettle = minOf(3000L, maxWait)
                delayFn(initialSettle)
                var waited = initialSettle

                while (true) {
                    if (!isHealing || netMode != NetMode.FIVE_G_BOOST) break
                    val okNow = validationMonitor.isCellularValidatedNow() ||
                        runCatching { connectivityProbe.isInternetReachable() }.getOrDefault(false)
                    if (okNow) {
                        revalidated = true
                        break
                    }
                    val remaining = maxWait - waited
                    if (remaining <= 0L) break
                    val step = minOf(Smart5gConfig.RECHECK_POLL_INTERVAL_MS, remaining)
                    delayFn(step)
                    waited += step
                }
            }

            stateMutex.withLock {
                if (!isHealing || netMode != NetMode.FIVE_G_BOOST || !environmentAllows5gLocked()) {
                    isHealing = false
                    stateStore.writeState(netMode, fivegLockUntilMs, false)
                    return
                }

                val elapsedMs = (clockMs() - healStartMs).coerceAtLeast(0L)

                if (revalidated) {
                    isHealing = false
                    last5gEnabledAtMs = clockMs()
                    silentStallStreak = 0
                    stateStore.writeState(NetMode.FIVE_G_BOOST, fivegLockUntilMs, false)
                    stateStore.recordEvent(
                        "5G Stall Healed",
                        true,
                        "Mobile data cycle restored connectivity in ${elapsedMs}ms; staying in 5G"
                    )
                } else if (config.fallbackTo4gOnStall) {
                    netMode = NetMode.FOUR_G_HEAL_LOCK
                    stateStore.writeState(netMode, fivegLockUntilMs, true)

                    validationMonitor.unregister()
                    val dropOk = runCatching { modemWriter.dropTo4g(config.mask4g) }.isSuccess
                    consecutiveStalls++
                    val lockMs = computeBackoffLockMs(config.healLockDurationMs, consecutiveStalls)
                    fivegLockUntilMs = clockMs() + lockMs
                    isHealing = false
                    netMode = NetMode.FOUR_G_IDLE
                    silentStallStreak = 0
                    stateStore.writeState(netMode, fivegLockUntilMs, false)

                    val lockMin = lockMs / 60_000L
                    stateStore.recordEvent(
                        "5G Stall -> 4G Heal Lock",
                        dropOk,
                        "Switched to 4G (${config.mask4g}) for ${lockMin}m (streak #$consecutiveStalls, fiveg_lock_until=$fivegLockUntilMs)"
                    )
                } else {
                    isHealing = false
                    last5gEnabledAtMs = clockMs()
                    stateStore.writeState(NetMode.FIVE_G_BOOST, fivegLockUntilMs, false)
                    stateStore.recordEvent(
                        "5G Stall Data Refreshed",
                        true,
                        "Refreshed data after ${elapsedMs}ms (4G fallback disabled)"
                    )
                }
            }
        } catch (t: Throwable) {
            stateMutex.withLock {
                if (isHealing) {
                    isHealing = false
                    stateStore.writeState(netMode, fivegLockUntilMs, false)
                }
            }
            throw t
        }
    }

    suspend fun onScreenChanged(isScreenOn: Boolean) {
        if (!isScreenOn) {
            if (config.dropTo4gOnScreenOff) {
                onDropToIdleForEnvironment(screenNowOn = false, wifiNowConnected = wifiConnected, reason = "Screen OFF")
            } else {
                stateMutex.withLock {
                    screenOn = false
                    silentStallStreak = 0
                }
            }
        } else {
            stateMutex.withLock {
                screenOn = true
                boostAboveSinceMs = null
                idleBelowSinceMs = null
                silentStallStreak = 0
            }
            if (config.mode == Smart5gMode.WATCHDOG_5G_FIRST) {
                onInitialize()
            }
        }
    }

    suspend fun onWifiChanged(isWifiConnected: Boolean) {
        if (isWifiConnected) {
            if (config.dropTo4gOnWifi) {
                onDropToIdleForEnvironment(screenNowOn = screenOn, wifiNowConnected = true, reason = "Wi-Fi Connected")
            } else {
                stateMutex.withLock {
                    wifiConnected = true
                    silentStallStreak = 0
                }
            }
        } else {
            stateMutex.withLock {
                wifiConnected = false
                boostAboveSinceMs = null
                idleBelowSinceMs = null
                silentStallStreak = 0
                consecutiveStalls = 0
            }
            if (config.mode == Smart5gMode.WATCHDOG_5G_FIRST) {
                onInitialize()
            }
        }
    }

    private suspend fun onDropToIdleForEnvironment(
        screenNowOn: Boolean,
        wifiNowConnected: Boolean,
        reason: String
    ) {
        stateMutex.withLock {
            screenOn = screenNowOn
            wifiConnected = wifiNowConnected
            boostAboveSinceMs = null
            idleBelowSinceMs = null
            silentStallStreak = 0
            val was5g = netMode != NetMode.FOUR_G_IDLE
            val wasHealing = isHealing
            isHealing = false
            validationMonitor.unregister()
            if (was5g) {
                if (!isCallBlocked()) {
                    runCatching { modemWriter.dropTo4g(config.mask4g) }
                }
                netMode = NetMode.FOUR_G_IDLE
                stateStore.writeState(netMode, fivegLockUntilMs, false)
                stateStore.recordEvent(
                    "Smart 5G Reset ($reason)",
                    true,
                    "Stopped monitor and dropped to 4G_IDLE"
                )
            } else if (wasHealing) {
                stateStore.writeState(netMode, fivegLockUntilMs, false)
            }
        }
    }

    suspend fun shutdown() {
        stateMutex.withLock {
            boostAboveSinceMs = null
            idleBelowSinceMs = null
            silentStallStreak = 0
            isHealing = false
            validationMonitor.unregister()
            netMode = NetMode.FOUR_G_IDLE
            stateStore.writeState(netMode, fivegLockUntilMs, false)
        }
    }
}

/**
 * Foreground-service lifecycle controller that owns the TrafficStats sampler,
 * CellularValidationMonitor, restore timer, and Smart5gStateEngine for an active Smart5gBoost rule.
 */
class Smart5gController(
    private val context: Context,
    private val workflowId: String,
    private val workflowName: String,
    initialConfig: Smart5gConfig
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var samplerJob: Job? = null
    private var healJob: Job? = null
    private var restoreJob: Job? = null
    private val binderListener = Shizuku.OnBinderReceivedListener {
        scope.launch {
            if (ShizukuBackend.hasPermission()) {
                engine.onInitialize()
                reconcileSampler()
                scheduleRestoreIfLocked()
            }
        }
    }

    private val stateStore = object : Smart5gStateStore {
        override fun readLockUntilMs(): Long {
            val raw = RelayApplication.instance.repository.getGlobalVariablesMap()["fiveg_lock_until"]
            return raw?.trim()?.toLongOrNull() ?: 0L
        }

        override fun writeState(netMode: NetMode, fivegLockUntilMs: Long, isHealing: Boolean) {
            val repo = RelayApplication.instance.repository
            repo.setVariable("net_mode", netMode.wireName)
            repo.setVariable("fiveg_lock_until", fivegLockUntilMs.toString())
            repo.setVariable("is_healing", isHealing.toString())
        }

        override fun recordEvent(triggerSource: String, success: Boolean, summary: String) {
            RelayApplication.instance.repository.recordLog(
                ExecutionLog(
                    workflowId = workflowId,
                    workflowName = workflowName,
                    triggerSource = triggerSource,
                    success = success,
                    summary = summary
                )
            )
        }
    }

    private val modemWriter: ShizukuModemWriter = ShizukuModemWriter()

    private val callStateProvider: CallStateProvider = CallStateProvider {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val mode = am?.mode ?: AudioManager.MODE_NORMAL
        mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION
    }

    private val validationMonitor: CellularValidationMonitor = CellularValidationMonitor(
        context = context,
        scope = scope,
        debounceMs = { engine.config.stallDebounceMs },
        graceMs = { Smart5gConfig.POST_SWITCH_GRACE_MS },
        onStallConfirmed = { triggerHeal() }
    )

    private val connectivityProbe: ConnectivityProbe = ConnectivityProbe {
        runCatching {
            val url = URL("http://connectivitycheck.gstatic.com/generate_204")
            val net = validationMonitor.getActiveCellularNetwork()
            val conn = (net?.openConnection(url) ?: url.openConnection()) as HttpURLConnection
            try {
                conn.connectTimeout = 2500
                conn.readTimeout = 2500
                conn.instanceFollowRedirects = false
                conn.useCaches = false
                conn.requestMethod = "HEAD"
                val code = conn.responseCode
                code == 204 || code in 200..299
            } finally {
                conn.disconnect()
            }
        }.getOrDefault(false)
    }

    private val engine: Smart5gStateEngine = Smart5gStateEngine(
        config = initialConfig,
        modemWriter = modemWriter,
        validationMonitor = validationMonitor,
        stateStore = stateStore,
        initialScreenOn = isScreenInteractive(),
        initialWifiConnected = isWifiCurrentlyConnected(),
        callStateProvider = callStateProvider,
        connectivityProbe = connectivityProbe
    )

    fun start() {
        stateStore.writeState(engine.netMode, engine.fivegLockUntilMs, engine.isHealing)
        runCatching { Shizuku.addBinderReceivedListenerSticky(binderListener) }
        scope.launch {
            repeat(32) {
                if (ShizukuBackend.hasPermission()) return@repeat
                delay(250L)
            }
            engine.onInitialize()
            reconcileSampler()
            scheduleRestoreIfLocked()
        }
    }

    fun updateConfig(newConfig: Smart5gConfig) {
        engine.config = newConfig
        scope.launch {
            engine.onInitialize()
            reconcileSampler()
            scheduleRestoreIfLocked()
        }
    }

    fun onScreenEvent(isScreenOn: Boolean) {
        if (!isScreenOn) {
            stopSampler()
            if (engine.config.dropTo4gOnScreenOff) {
                healJob?.cancel()
                healJob = null
            }
        }
        scope.launch {
            engine.onScreenChanged(isScreenOn)
            reconcileSampler()
            scheduleRestoreIfLocked()
        }
    }

    fun onWifiStateChanged(connected: Boolean) {
        if (connected) {
            stopSampler()
            if (engine.config.dropTo4gOnWifi) {
                healJob?.cancel()
                healJob = null
            }
        }
        scope.launch {
            engine.onWifiChanged(connected)
            reconcileSampler()
            scheduleRestoreIfLocked()
        }
    }

    private fun triggerHeal() {
        if (healJob?.isActive == true) return
        healJob = scope.launch {
            engine.onValidationStallConfirmed()
            scheduleRestoreIfLocked()
        }
    }

    @Synchronized
    private fun scheduleRestoreIfLocked() {
        restoreJob?.cancel()
        restoreJob = null
        if (engine.config.mode != Smart5gMode.WATCHDOG_5G_FIRST || !engine.config.autoRestore5gAfterLock) {
            return
        }
        val remainingMs = engine.fivegLockUntilMs - System.currentTimeMillis()
        if (remainingMs > 0L) {
            restoreJob = scope.launch {
                delay(remainingMs + 250L)
                engine.onHealLockExpired()
            }
        }
    }

    @Synchronized
    private fun reconcileSampler() {
        if (engine.shouldRunSampler() || engine.shouldRunSilentMonitor()) {
            if (samplerJob?.isActive != true) {
                samplerJob = scope.launch { runTrafficSamplerLoop() }
            }
        } else {
            stopSampler()
        }
    }

    @Synchronized
    private fun stopSampler() {
        samplerJob?.cancel()
        samplerJob = null
    }

    private suspend fun runTrafficSamplerLoop() {
        var prevRx = readMobileRxBytes()
        var prevTx = readMobileTxBytes()
        var prevTimeMs = System.currentTimeMillis()
        var silentAccumTx = 0L
        var silentAccumRx = 0L
        var silentTick = 0

        while (scope.isActive && (engine.shouldRunSampler() || engine.shouldRunSilentMonitor())) {
            val isBoostMode = engine.shouldRunSampler()
            delay(if (isBoostMode) 1000L else 2000L)
            if (!engine.shouldRunSampler() && !engine.shouldRunSilentMonitor()) break

            val nowMs = System.currentTimeMillis()
            val nowRx = readMobileRxBytes()
            val nowTx = readMobileTxBytes()
            val elapsedMs = (nowMs - prevTimeMs).coerceAtLeast(1L)
            val deltaRx = if (prevRx >= 0L && nowRx >= prevRx) nowRx - prevRx else 0L
            val deltaTx = if (prevTx >= 0L && nowTx >= prevTx) nowTx - prevTx else 0L
            prevRx = nowRx
            prevTx = nowTx
            prevTimeMs = nowMs

            if (isBoostMode) {
                val mbps = ((deltaRx + deltaTx) * 8.0) / (elapsedMs * 1000.0)
                engine.onThroughputSample(mbps)
                silentAccumTx += deltaTx
                silentAccumRx += deltaRx
                silentTick++
                if (silentTick >= 2) {
                    engine.onSilentTrafficSample(silentAccumTx, silentAccumRx)
                    silentAccumTx = 0L
                    silentAccumRx = 0L
                    silentTick = 0
                }
            } else {
                engine.onSilentTrafficSample(deltaTx, deltaRx)
            }
        }
    }

    private fun readMobileRxBytes(): Long {
        val rx = TrafficStats.getMobileRxBytes()
        return if (rx == TrafficStats.UNSUPPORTED.toLong()) -1L else rx
    }

    private fun readMobileTxBytes(): Long {
        val tx = TrafficStats.getMobileTxBytes()
        return if (tx == TrafficStats.UNSUPPORTED.toLong()) -1L else tx
    }

    private fun isScreenInteractive(): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        return pm?.isInteractive ?: true
    }

    private fun isWifiCurrentlyConnected(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val active = runCatching { cm.activeNetwork }.getOrNull() ?: return false
        val caps = runCatching { cm.getNetworkCapabilities(active) }.getOrNull() ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    fun stop() {
        runCatching { Shizuku.removeBinderReceivedListener(binderListener) }
        stopSampler()
        healJob?.cancel()
        healJob = null
        restoreJob?.cancel()
        restoreJob = null
        validationMonitor.unregister()
        scope.launch {
            runCatching { engine.shutdown() }
            scope.cancel()
        }
    }

    companion object {
        fun findActiveSpec(workflows: List<Workflow>): Pair<Workflow, TriggerSpec.Smart5gBoost>? {
            for (wf in workflows) {
                if (!wf.enabled) continue
                val trig = wf.triggers.filterIsInstance<TriggerSpec.Smart5gBoost>().firstOrNull()
                if (trig != null) return wf to trig
            }
            return null
        }
    }
}
