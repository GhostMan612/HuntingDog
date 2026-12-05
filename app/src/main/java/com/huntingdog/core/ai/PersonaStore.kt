// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

fun interface HoundTokenizer {
    fun encode(text: String): IntArray
}

object OfflineByteTokenizer : HoundTokenizer {
    override fun encode(text: String): IntArray = text.toByteArray(Charsets.UTF_8).map { it.toInt() and 255 }.toIntArray()
}

data class PersonaStack(val soul: String, val intent: String, val memory: String) {
    fun prefix(): String = "Hunting Dog\n[soul]\n$soul\n[intent]\n$intent\n[memory]\n$memory\n"
    companion object {
        val DEFAULT = PersonaStack(
            "Offline field assistant. Never grant harvest clearance. Verify with MN DNR.",
            "Use verified local tools. Keep private locations private.",
            ""
        )
    }
}

data class BudgetedPersona(val stack: PersonaStack, val tokens: IntArray, val shortened: Boolean)

object PersonaBudget {
    const val MAX_DOCUMENT_CHARS = 65_536

    fun fit(stack: PersonaStack, tokenizer: HoundTokenizer, maxTokens: Int): BudgetedPersona {
        require(maxTokens > 0)
        require(listOf(stack.soul, stack.intent, stack.memory).all { it.length <= MAX_DOCUMENT_CHARS }) { "Persona document too large" }
        require(tokenizer.encode(PersonaStack("", "", "").prefix()).size <= maxTokens) { "Prefix budget too small" }
        var result = stack
        for (field in listOf("memory", "intent", "soul")) {
            if (tokenizer.encode(result.prefix()).size <= maxTokens) break
            val text = when (field) { "memory" -> result.memory; "intent" -> result.intent; else -> result.soul }
            fun replacing(value: String): PersonaStack = when (field) {
                "memory" -> result.copy(memory = value)
                "intent" -> result.copy(intent = value)
                else -> result.copy(soul = value)
            }
            val points = text.codePoints().toArray()
            var low = 0
            var high = points.size
            var fitted = ""
            while (low <= high) {
                val middle = (low + high) / 2
                val candidate = String(points, 0, middle)
                if (tokenizer.encode(replacing(candidate).prefix()).size <= maxTokens) {
                    fitted = candidate
                    low = middle + 1
                } else high = middle - 1
            }
            result = replacing(fitted)
        }
        val tokens = tokenizer.encode(result.prefix())
        check(tokens.size <= maxTokens)
        return BudgetedPersona(result, tokens, result != stack)
    }
}

class PersonaStore(private val directory: File) {
    @Synchronized
    fun read(): PersonaStack {
        fun document(name: String, fallback: String): String {
            val file = File(directory, name)
            if (!file.exists()) return fallback
            require(file.length() <= PersonaBudget.MAX_DOCUMENT_CHARS * 4L) { "Persona file exceeds limit" }
            return file.readText(Charsets.UTF_8).also { require(it.length <= PersonaBudget.MAX_DOCUMENT_CHARS) }
        }
        return PersonaStack(document("soul.md", PersonaStack.DEFAULT.soul),
            document("intent.md", PersonaStack.DEFAULT.intent), document("memory.md", ""))
    }

    @Synchronized
    fun apply(stack: PersonaStack, tokenizer: HoundTokenizer, maxTokens: Int): BudgetedPersona {
        val result = PersonaBudget.fit(stack, tokenizer, maxTokens)
        check(directory.isDirectory || directory.mkdirs()) { "Persona directory unavailable" }
        val staged = mutableListOf<Pair<File, File>>()
        try {
            for ((name, text) in listOf("soul.md" to result.stack.soul, "intent.md" to result.stack.intent, "memory.md" to result.stack.memory)) {
                val temporary = File.createTempFile("persona-", ".partial", directory)
                staged += temporary to File(directory, name)
                FileOutputStream(temporary).use { output ->
                    output.write(text.toByteArray(Charsets.UTF_8))
                    output.fd.sync()
                }
            }
            staged.forEach { (temporary, target) ->
                Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally { staged.forEach { it.first.delete() } }
        return result
    }
}
