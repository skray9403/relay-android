package com.relay.automation.backend

import com.relay.automation.engine.ExecutionContext
import org.mozilla.javascript.Context as RhinoContext
import org.mozilla.javascript.ScriptableObject

object JavaScriptBackend {
    fun evaluate(script: String, execCtx: ExecutionContext): String {
        val rhino = RhinoContext.enter()
        return try {
            rhino.optimizationLevel = -1 // Required on Android Dalvik/ART
            val scope = rhino.initStandardObjects()
            ScriptableObject.putProperty(scope, "input", execCtx.lastOutput.asString())
            ScriptableObject.putProperty(scope, "vars", JsVarBridge(execCtx))
            val result = rhino.evaluateString(scope, script, "RelayScript", 1, null)
            RhinoContext.toString(result)
        } finally {
            RhinoContext.exit()
        }
    }

    class JsVarBridge(private val ctx: ExecutionContext) {
        fun get(key: String): String = ctx.localVars[key] ?: ctx.globalVars[key] ?: ""
        fun set(key: String, value: String) {
            ctx.localVars[key] = value
        }
    }
}
