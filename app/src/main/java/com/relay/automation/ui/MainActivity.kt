package com.relay.automation.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.relay.automation.RelayApplication
import com.relay.automation.model.TriggerSpec
import com.relay.automation.model.TypedValue
import com.relay.automation.ui.theme.RelayTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleDeepLink(intent)
        setContent {
            RelayTheme {
                RelayApp()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleDeepLink(intent)
    }

    private fun handleDeepLink(intent: Intent?) {
        if (intent?.action != Intent.ACTION_VIEW) return
        val uri = intent.data ?: return
        if (uri.scheme == "relay" && uri.host == "run") {
            val target = uri.getQueryParameter("id") ?: return
            val input = uri.getQueryParameter("input").orEmpty()
            // Clear data so configuration changes / rotation do not re-trigger the workflow
            intent.data = null
            val app = RelayApplication.instance
            app.appScope.launch(Dispatchers.IO) {
                app.initialLoadJob.join()
                val wf = app.repository.workflows.value.firstOrNull { wf ->
                    wf.enabled && (
                        wf.triggers.any { it is TriggerSpec.DeepLink && it.slug.equals(target, ignoreCase = true) } ||
                            (wf.id == target && wf.allowExternalTrigger)
                        )
                } ?: return@launch
                app.runner.run(
                    workflow = wf,
                    triggerSource = "Deep Link",
                    initialInput = if (input.isBlank()) TypedValue.Empty else TypedValue.Text(input),
                    isUntrustedExternal = !wf.allowExternalTrigger
                )
            }
        }
    }
}
