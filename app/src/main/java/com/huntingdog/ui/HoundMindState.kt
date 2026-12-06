// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui

import com.huntingdog.core.ai.GgufModelSpec
import com.huntingdog.core.ai.HoundResponse
import com.huntingdog.core.ai.ModelTransferProgress
import com.huntingdog.core.ai.PersonaStack

data class HoundMindState(
    val access: Boolean = false,
    val ready: Boolean = false,
    val busy: Boolean = false,
    val advice: String = "",
    val persona: PersonaStack = PersonaStack.DEFAULT,
    val shortened: Boolean = false,
    val prefixTokens: Int = 0,
    val models: List<GgufModelSpec> = emptyList(),
    val sharedGgufDir: String = "",
    val sharedGgufFiles: List<String> = emptyList(),
    val linkedGgufTree: Boolean = false,
    val loadedModel: String? = null,
    val nativeTokenizer: Boolean = false,
    val transfer: ModelTransferProgress? = null,
    val response: HoundResponse? = null,
    val message: String = "Offline deterministic tools are available to entitled users. Load a verified GGUF model for native inference."
)
