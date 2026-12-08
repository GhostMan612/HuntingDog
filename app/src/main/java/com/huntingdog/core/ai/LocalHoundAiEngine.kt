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
    private val fallbackContextTokens: Int = 1024,
    /** Null until the finish step wires the shared store in (no UI selection exists yet). */
    private val sharedLoader: SharedGgufLoader? = null
) : HoundAiEngine {
    private val mutex = Mutex()
    private var loadedPath: String? = null
    private var contextTokens = fallbackContextTokens
    private var stack = PersonaStack.DEFAULT
    private var sharedLoaded = false
    private var loadedSharedInfo: SharedModelInfo? = null

    private fun tokenizer(): HoundTokenizer = if (runtime.loaded) runtime else OfflineByteTokenizer
    private fun prefixBudget(): Int = contextTokens / 2

    override suspend fun loadModel(modelPath: String, maxContextTokens: Int): Result<Unit> = mutex.withLock {
        try {
            tools.requireAccess()
            check(runtime.available) { "Native llama.cpp library is unavailable on this device. Verified weights can be stored, but GGUF inference is unavailable." }
            val spec = verifyModel(modelPath)
            require(maxContextTokens == spec.tier.contextTokens) { "Context must match hardware tier" }
            if (loadedPath != modelPath || contextTokens != maxContextTokens || !runtime.loaded) {
                unloadLocked()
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
            unloadLocked()
            Result.failure(failure)
        }
    }

    /**
     * Loads a model from the shared GGUF store via the fd path (spec §8/D5):
     * [SharedGgufLoader] verifies the SHA-256, holds the fd open for the
     * model's lifetime, and passes `/proc/self/fd/<n>` to the existing
     * `nativeLoad`. The private-dir path ([loadModel]) is untouched.
     * [confirmUnknownHash] is invoked with the file name and computed hash
     * only for a file unknown to any catalog/index; the UI turns it into a
     * dialog naming the file and its hash (spec §11). The UI call site that
     * selects a [SharedModelInfo] does not exist yet — that is the finish
     * step; this is the clean entry point it will call.
     */
    suspend fun loadSharedModel(
        info: SharedModelInfo,
        maxContextTokens: Int,
        confirmUnknownHash: (file: String, sha256: String) -> Boolean
    ): Result<Unit> = mutex.withLock {
        try {
            tools.requireAccess()
            check(runtime.available) { "Native llama.cpp library is unavailable on this device. Verified weights can be stored, but GGUF inference is unavailable." }
            val loader = requireNotNull(sharedLoader) { "Shared GGUF store is not configured for this engine." }
            require(maxContextTokens in HoundModelTier.entries.map { it.contextTokens }) { "Context must match hardware tier" }
            if (sharedLoaded && loadedSharedInfo == info && contextTokens == maxContextTokens && runtime.loaded) {
                return@withLock Result.success(Unit)
            }
            unloadLocked()
            val loaded = loader.loadSharedModel(info, maxContextTokens, confirmUnknownHash)
            contextTokens = maxContextTokens
            val fitted = PersonaBudget.fit(personas.read(), runtime, prefixBudget())
            runtime.replaceStaticPrefix(fitted.tokens)
            stack = fitted.stack
            loadedPath = loaded.fdPath
            sharedLoaded = true
            loadedSharedInfo = info
            Result.success(Unit)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) {
            unloadLocked()
            Result.failure(failure)
        }
    }

    /**
     * Unloads whatever is loaded and closes the shared fd when the loaded
     * model came from the shared store. Used by [loadModel],
     * [loadSharedModel], and [unload] alike, so switching between a
     * private-dir model and a shared model never leaks an fd.
     */
    private suspend fun unloadLocked() {
        if (sharedLoaded) {
            sharedLoader?.unload()
            sharedLoaded = false
            loadedSharedInfo = null
        } else {
            runtime.unload()
        }
        loadedPath = null
        contextTokens = fallbackContextTokens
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
        unloadLocked()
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
