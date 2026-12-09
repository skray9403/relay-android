package com.relay.automation.service

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.relay.automation.RelayApplication
import com.relay.automation.model.TriggerSpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

open class BaseRelayQuickTileService(private val slot: Int) : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        val tile = qsTile ?: return
        val wf = findTileWorkflow()
        tile.label = wf?.name ?: "Relay Tile #$slot"
        tile.state = if (wf != null) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }

    override fun onClick() {
        super.onClick()
        val wf = findTileWorkflow() ?: return
        CoroutineScope(Dispatchers.IO).launch {
            RelayApplication.instance.runner.run(wf, "Quick Settings Tile #$slot")
        }
    }

    private fun findTileWorkflow() = RelayApplication.instance.repository.workflows.value
        .firstOrNull { wf ->
            wf.enabled && wf.triggers.any { it is TriggerSpec.QuickTile && it.tileSlot == slot }
        }
        ?: if (slot == 1) {
            RelayApplication.instance.repository.workflows.value.firstOrNull { it.enabled }
        } else null
}

class RelayQuickTileService : BaseRelayQuickTileService(1)
class RelayQuickTileService2 : BaseRelayQuickTileService(2)
class RelayQuickTileService3 : BaseRelayQuickTileService(3)
