package com.relay.automation.engine

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed class PromptRequest {
    data class Menu(val title: String, val options: List<String>, val deferred: CompletableDeferred<String?>) : PromptRequest()
    data class TextInput(val title: String, val defaultValue: String, val deferred: CompletableDeferred<String?>) : PromptRequest()
    data class QuickLook(val title: String, val content: String, val deferred: CompletableDeferred<String?>) : PromptRequest()
}

class InteractivePromptBus {
    private val _activePrompt = MutableStateFlow<PromptRequest?>(null)
    val activePrompt: StateFlow<PromptRequest?> = _activePrompt.asStateFlow()

    suspend fun askMenu(title: String, options: List<String>): String? {
        val deferred = CompletableDeferred<String?>()
        _activePrompt.value = PromptRequest.Menu(title, options, deferred)
        return try {
            deferred.await()
        } finally {
            _activePrompt.value = null
        }
    }

    suspend fun askInput(title: String, defaultValue: String): String? {
        val deferred = CompletableDeferred<String?>()
        _activePrompt.value = PromptRequest.TextInput(title, defaultValue, deferred)
        return try {
            deferred.await()
        } finally {
            _activePrompt.value = null
        }
    }

    suspend fun showQuickLook(title: String, content: String) {
        val deferred = CompletableDeferred<String?>()
        _activePrompt.value = PromptRequest.QuickLook(title, content, deferred)
        try {
            deferred.await()
        } finally {
            _activePrompt.value = null
        }
    }

    fun submit(result: String?) {
        when (val req = _activePrompt.value) {
            is PromptRequest.Menu -> req.deferred.complete(result)
            is PromptRequest.TextInput -> req.deferred.complete(result)
            is PromptRequest.QuickLook -> req.deferred.complete(result)
            null -> Unit
        }
    }
}
