package com.relay.automation

import android.app.Application
import com.relay.automation.data.RelayRepository
import com.relay.automation.engine.InteractivePromptBus
import com.relay.automation.engine.WorkflowRunner
import com.relay.automation.service.RelayForegroundService
import com.relay.automation.service.TriggerScheduler

class RelayApplication : Application() {
    lateinit var repository: RelayRepository
        private set
    lateinit var promptBus: InteractivePromptBus
        private set
    lateinit var runner: WorkflowRunner
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        repository = RelayRepository(this)
        promptBus = InteractivePromptBus()
        runner = WorkflowRunner(this, repository, promptBus)
        repository.seedPresetsIfEmpty()
        TriggerScheduler.syncAll(this, repository.workflows.value)
        RelayForegroundService.startIfEnabled(this)
    }

    companion object {
        lateinit var instance: RelayApplication
            private set
    }
}
