// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

data class LlamaReply(val text: String, val prefillMs: Long, val prefixReused: Boolean)

interface LlamaRuntimeBridge : HoundTokenizer {
    val available: Boolean
    val loaded: Boolean
    suspend fun load(modelPath: String, contextTokens: Int)
    suspend fun replaceStaticPrefix(tokens: IntArray)
    suspend fun complete(prompt: String, maxOutputTokens: Int): LlamaReply
    suspend fun unload()

    // Best-effort abort for an in-flight generation. The default is a no-op
    // for runtimes without native work (e.g. UnavailableLlamaRuntime and test
    // fakes); NativeLlamaRuntime forwards it to the JNI abort flag.
    fun requestAbort() = Unit
}

class UnavailableLlamaRuntime : LlamaRuntimeBridge {
    override val available = false
    override val loaded = false
    override fun encode(text: String): IntArray = error("GGUF tokenizer unavailable")
    override suspend fun load(modelPath: String, contextTokens: Int): Unit = error("Native llama.cpp library is unavailable; offline rules remain available.")
    override suspend fun replaceStaticPrefix(tokens: IntArray): Unit = error("Native runtime unavailable")
    override suspend fun complete(prompt: String, maxOutputTokens: Int): LlamaReply = error("Native runtime unavailable")
    override suspend fun unload() = Unit
}
