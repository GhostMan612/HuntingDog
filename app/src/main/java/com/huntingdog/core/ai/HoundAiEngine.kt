// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

import kotlinx.coroutines.flow.Flow

sealed interface HoundToolCall {
    data class DropPin(val pinType: String, val label: String, val bearingDeg: Double?) : HoundToolCall
    data class CheckDnr(val species: String, val lat: Double, val lon: Double) : HoundToolCall
    data class SurvivalLookup(val query: String) : HoundToolCall
    data class LogJournal(val text: String) : HoundToolCall
}

data class HoundResponse(
    val text: String,
    val toolCalls: List<HoundToolCall> = emptyList(),
    val prefillMs: Long = 0L
)

interface HoundAiEngine {
    suspend fun loadModel(modelPath: String, maxContextTokens: Int): Result<Unit>
    suspend fun refreshPersonaPrefix(soulMd: String, intentMd: String, memoryMd: String)
    fun ask(prompt: String): Flow<HoundResponse>
    suspend fun unload()
}
