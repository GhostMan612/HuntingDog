// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class LocalHoundAiEngine(
    private val runtime: LlamaRuntimeBridge,
    private val tools: HoundToolRouter,
    private val personas: PersonaStore,
    private val verifyModel: (String) -> GgufModelSpec,
    private val fallbackContextTokens: Int = 1024
) : HoundAiEngine {
    private val mutex = Mutex()
    private var loadedPath: String? = null
    private var contextTokens = fallbackContextTokens
    private var stack = PersonaStack.DEFAULT

    private fun tokenizer(): HoundTokenizer = if (runtime.loaded) runtime else OfflineByteTokenizer
    private fun prefixBudget(): Int = contextTokens / 2

    override suspend fun loadModel(modelPath: String, maxContextTokens: Int): Result<Unit> = mutex.withLock {
        try {
            tools.requireAccess()
            check(runtime.available) { "Native llama.cpp library is unavailable on this device. Verified weights can be stored, but GGUF inference is unavailable." }
            val spec = verifyModel(modelPath)
            require(maxContextTokens == spec.tier.contextTokens) { "Context must match hardware tier" }
            if (loadedPath != modelPath || contextTokens != maxContextTokens || !runtime.loaded) {
                runtime.unload()
                loadedPath = null
                runtime.load(modelPath, maxContextTokens)
                contextTokens = maxContextTokens
                val fitted = PersonaBudget.fit(personas.read(), runtime, prefixBudget())
                runtime.replaceStaticPrefix(fitted.tokens)
                stack = fitted.stack
                loadedPath = modelPath
            }
            Result.success(Unit)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) {
            runtime.unload()
            loadedPath = null
            contextTokens = fallbackContextTokens
            Result.failure(failure)
        }
    }

    suspend fun applyPersona(draft: PersonaStack): BudgetedPersona = mutex.withLock {
        applyPersonaLocked(draft)
    }

    private suspend fun applyPersonaLocked(draft: PersonaStack): BudgetedPersona {
        tools.requireAccess()
        val fitted = PersonaBudget.fit(draft, tokenizer(), prefixBudget())
        if (runtime.loaded) runtime.replaceStaticPrefix(fitted.tokens)
        val saved = personas.apply(fitted.stack, tokenizer(), prefixBudget())
        stack = saved.stack
        return saved.copy(shortened = fitted.shortened)
    }

    suspend fun rememberPreference(text: String): BudgetedPersona {
        require(text.isNotBlank() && text.length <= 2048)
        return applyPersona(personas.read().let { it.copy(memory = "- ${text.trim()}\n${it.memory}") })
    }

    override fun ask(prompt: String): Flow<HoundResponse> = flow {
        try {
            tools.requireAccess()
            require(prompt.isNotBlank() && prompt.length <= 16_384)
            val call = tools.parse(prompt)
            if (call != null) {
                val result = tools.execute(call)
                emit(HoundResponse(result.text, toolResults = listOf(result)))
            } else if (isDnrShaped(prompt)) {
                val result = HoundToolResult("check_dnr", tools.dnr(dnrSpecies(prompt)))
                emit(HoundResponse(result.text, toolResults = listOf(result)))
            } else if (runtime.loaded) {
                val response = try {
                    mutex.withLock {
                        tools.requireAccess()
                        require(runtime.encode(prompt).size + runtime.encode(stack.prefix()).size + 256 <= contextTokens) {
                            "Request exceeds the model context; shorten the prompt."
                        }
                        val reply = try {
                            runtime.complete(prompt, 256)
                        } catch (cancelled: CancellationException) {
                            runtime.requestAbort()
                            throw cancelled
                        }
                        require(reply.prefillMs >= 0)
                        HoundResponse("Unverified local model output; not legal or medical advice. Verify with MN DNR.\n${reply.text}",
                            prefillMs = reply.prefillMs, nativePrefillMeasured = true, prefixReused = reply.prefixReused)
                    }
                } catch (failure: IllegalStateException) {
                    if (failure.message?.contains("could not process this prompt") == true ||
                        failure.message?.contains("tokenisation failed") == true) {
                        emit(HoundResponse("Model could not process this prompt. Shorten it or reload the model."))
                        return@flow
                    }
                    throw failure
                }
                emit(response)
            } else {
                val result = tools.execute(HoundToolCall.SurvivalLookup(prompt.take(512)))
                emit(HoundResponse("${result.text}\n\n${HoundToolRouter.HELP}", toolResults = listOf(result)))
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) {
            emit(HoundResponse("Request rejected: ${failure.message?.take(300) ?: "local operation unavailable"}. Existing vault data was not reset."))
        }
    }

    override suspend fun unload() = mutex.withLock {
        runtime.unload()
        loadedPath = null
        contextTokens = fallbackContextTokens
    }

    companion object {
        // M1: the DNR branch fires only on genuine DNR intent. "take", "kill",
        // "recover" and "drone" are ordinary verbs and no longer hijack a prompt
        // to the DNR dump — with a model loaded, "take notes" now reaches the
        // model instead. A DNR-shaped prompt ("is deer season open?") still
        // bypasses the model even when one is loaded.
        internal val DNR_INTENT = Regex("(?i)\\b(dnr|season|seasons|regulation|regulations|legal|harvest|hunting|fishing)\\b")

        // M1: species are matched on word boundaries, so "reindeer" no longer
        // matches "deer". Extend this list (or drive it from the seed pack)
        // when new species gain regulations.
        internal val DNR_SPECIES = Regex("(?i)\\b(deer|pheasant|walleye|pike|bass|muskie|muskellunge|trout|grouse|turkey|bear|duck|goose|crappie|perch|catfish|sturgeon|sunfish|bluegill)\\b")

        internal fun isDnrShaped(prompt: String): Boolean = DNR_INTENT.containsMatchIn(prompt)

        internal fun dnrSpecies(prompt: String): String = DNR_SPECIES.find(prompt)?.value?.lowercase().orEmpty()
    }
}
