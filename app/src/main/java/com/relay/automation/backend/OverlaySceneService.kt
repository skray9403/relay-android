package com.relay.automation.backend

import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.relay.automation.RelayApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class OverlaySceneService : Service() {
    private var windowManager: WindowManager? = null
    private var rootView: View? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        val title = intent?.getStringExtra("title") ?: "Relay Scene"
        val body = intent?.getStringExtra("body").orEmpty()
        val buttonLabel = intent?.getStringExtra("button_label") ?: "Dismiss"
        val buttonWorkflowId = intent?.getStringExtra("button_workflow_id").orEmpty()

        removeOverlay()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 36, 48, 36)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#EE1C1B1F"))
                cornerRadius = 48f
            }
        }
        container.addView(TextView(this).apply {
            text = title
            setTextColor(Color.WHITE)
            textSize = 18f
        })
        if (body.isNotBlank()) {
            container.addView(TextView(this).apply {
                text = body
                setTextColor(Color.parseColor("#CAC4D0"))
                textSize = 14f
                setPadding(0, 16, 0, 24)
            })
        }
        container.addView(Button(this).apply {
            text = buttonLabel
            setOnClickListener {
                if (buttonWorkflowId.isNotBlank()) {
                    val app = RelayApplication.instance
                    app.repository.getWorkflow(buttonWorkflowId)?.let { wf ->
                        CoroutineScope(Dispatchers.IO).launch { app.runner.run(wf, "Overlay Scene") }
                    }
                }
                removeOverlay()
                stopSelf()
            }
        })

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = 160
        }

        rootView = container
        windowManager?.addView(container, params)
        return START_NOT_STICKY
    }

    private fun removeOverlay() {
        rootView?.let { v -> runCatching { windowManager?.removeView(v) } }
        rootView = null
    }

    override fun onDestroy() {
        removeOverlay()
        super.onDestroy()
    }

    companion object {
        fun show(context: Context, title: String, body: String, buttonLabel: String, buttonWorkflowId: String) {
            if (!Settings.canDrawOverlays(context)) {
                throw SecurityException("Grant Display Over Other Apps permission in Power -> Permissions")
            }
            val intent = Intent(context, OverlaySceneService::class.java).apply {
                putExtra("title", title)
                putExtra("body", body)
                putExtra("button_label", buttonLabel)
                putExtra("button_workflow_id", buttonWorkflowId)
            }
            context.startService(intent)
        }
    }
}
