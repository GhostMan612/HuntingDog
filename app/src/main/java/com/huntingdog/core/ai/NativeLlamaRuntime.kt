// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

data class NativeReply(val text: String, val prefillMs: Long, val prefixReused: Boolean)

object NativeLlamaJni {
    val isLoaded: Boolean = try {
        System.loadLibrary("hound_llama")
        true
    } catch (_: Throwable) {
        false
    }

    @JvmStatic
    external fun nativeLoad(modelPath: String, contextTokens: Int, threads: Int): Long

    @JvmStatic
    external fun nativeTokenize(handle: Long, text: String): IntArray?

    @JvmStatic
    external fun nativeReplaceStaticPrefix(handle: Long, tokens: IntArray): Long

    @JvmStatic
    external fun nativeComplete(handle: Long, prompt: String, maxOutputTokens: Int): NativeReply?

    @JvmStatic
    external fun nativeAbort(handle: Long)

    @JvmStatic
    external fun nativeUnload(handle: Long)
}

internal fun clampLlamaThreads(processors: Int): Int = processors.coerceIn(1, 4)

class NativeLlamaRuntime : LlamaRuntimeBridge {
    override val available: Boolean get() = NativeLlamaJni.isLoaded

    @Volatile
    var lastStaticPrefixPrefillMs: Long = 0L
        private set

    @Volatile
    var lastCompletePrefillMs: Long = 0L
        private set

    private val lock = Any()

    @Volatile
    private var handle: Long = 0L

    override val loaded: Boolean get() = handle != 0L

    override fun encode(text: String): IntArray = synchronized(lock) {
        val current = handle
        if (current == 0L) throw IllegalStateException("Native model is not loaded")
        NativeLlamaJni.nativeTokenize(current, text)
            ?: throw IllegalStateException("Native tokenisation failed for this prompt")
    }

    override suspend fun load(modelPath: String, contextTokens: Int) {
        synchronized(lock) {
            unloadLocked()
            if (!available) throw IllegalStateException("Native llama.cpp library is unavailable on this device")
            val threads = clampLlamaThreads(Runtime.getRuntime().availableProcessors())
            val created = NativeLlamaJni.nativeLoad(modelPath, contextTokens, threads)
            if (created == 0L) throw IllegalStateException("Native model load failed for the supplied GGUF file")
            handle = created
            lastStaticPrefixPrefillMs = 0L
            lastCompletePrefillMs = 0L
        }
    }

    override suspend fun replaceStaticPrefix(tokens: IntArray) {
        synchronized(lock) {
            val current = handle
            if (current == 0L) throw IllegalStateException("Native model is not loaded")
            lastStaticPrefixPrefillMs = NativeLlamaJni.nativeReplaceStaticPrefix(current, tokens)
        }
    }

    override suspend fun complete(prompt: String, maxOutputTokens: Int): LlamaReply = synchronized(lock) {
        val current = handle
        if (current == 0L) throw IllegalStateException("Native model is not loaded")
        val reply = NativeLlamaJni.nativeComplete(current, prompt, maxOutputTokens)
            ?: throw IllegalStateException("model could not process this prompt")
        lastCompletePrefillMs = reply.prefillMs
        LlamaReply(reply.text, reply.prefillMs, reply.prefixReused)
    }

    override fun requestAbort() {
        // No lock: the point is to reach an in-flight nativeComplete that is
        // itself holding the lock. The native side checks this flag on every
        // generation step, so unload() (below) only waits for the current step.
        val current = handle
        if (current != 0L) runCatching { NativeLlamaJni.nativeAbort(current) }
    }

    override suspend fun unload() {
        requestAbort()
        synchronized(lock) { unloadLocked() }
    }

    private fun unloadLocked() {
        val current = handle
        if (current != 0L) {
            handle = 0L
            NativeLlamaJni.nativeUnload(current)
            lastStaticPrefixPrefillMs = 0L
            lastCompletePrefillMs = 0L
        }
    }
}
