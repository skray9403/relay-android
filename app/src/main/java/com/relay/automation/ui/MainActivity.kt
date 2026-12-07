package com.relay.automation.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.relay.automation.RelayApplication
import com.relay.automation.model.TypedValue
import com.relay.automation.ui.theme.RelayTheme
import kotlinx.coroutines.CoroutineScope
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
        handleDeepLink(intent)
    }

    private fun handleDeepLink(intent: Intent?) {
        val uri = intent?.data ?: return
        if (uri.scheme == "relay" && uri.host == "run") {
            val id = uri.getQueryParameter("id") ?: return
            val input = uri.getQueryParameter("input").orEmpty()
            val app = RelayApplication.instance
            val wf = app.repository.getWorkflow(id) ?: return
            CoroutineScope(Dispatchers.IO).launch {
                app.runner.run(wf, "Deep Link", if (input.isBlank()) TypedValue.Empty else TypedValue.Text(input))
            }
        }
    }
}
