package com.relay.automation

import android.app.Application
import com.relay.automation.data.RelayRepository
import com.relay.automation.engine.InteractivePromptBus
import com.relay.automation.engine.WorkflowRunner
import com.relay.automation.service.RelayForegroundService
import com.relay.automation.service.SystemIntegrationManager
import com.relay.automation.service.TriggerScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class RelayApplication : Application() {
    lateinit var repository: RelayRepository
        private set
    lateinit var promptBus: InteractivePromptBus
        private set
    lateinit var runner: WorkflowRunner
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        instance = this
        repository = RelayRepository(this)
        promptBus = InteractivePromptBus()
        runner = WorkflowRunner(this, repository, promptBus)
        appScope.launch {
            repository.refreshAll()
            repository.seedPresetsIfEmpty()
            val current = repository.workflows.value
            TriggerScheduler.syncAll(this@RelayApplication, current)
            RelayForegroundService.syncServiceState(this@RelayApplication, current)
            SystemIntegrationManager.syncAll(this@RelayApplication, current)
        }
    }

    companion object {
        lateinit var instance: RelayApplication
            private set
    }
}
