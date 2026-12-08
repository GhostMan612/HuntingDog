// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.ai

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.result.contract.ActivityResultContract
import com.huntingdog.core.ai.SharedGgufStoreLogic

/**
 * Tree picker for the shared GGUF folder (spec D2/D9): like
 * `ActivityResultContracts.OpenDocumentTree` but always passes a
 * [DocumentsContract.EXTRA_INITIAL_URI] — the canonical
 * `Documents/.Sovereign_GGUFs` folder when the caller passes null, or the
 * caller's URI otherwise — so the user is nudged to the same folder in
 * every Sovereign app. Display hint only: it grants nothing, does not
 * force the pick, and does not validate that siblings picked the same
 * folder. Device leg T1 confirms the exact URI and the
 * not-yet-created-folder case.
 */
class OpenSharedGgufTree : ActivityResultContract<Uri?, Uri?>() {
    override fun createIntent(context: Context, input: Uri?): Intent =
        Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            .addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
            )
            .putExtra(
                DocumentsContract.EXTRA_INITIAL_URI,
                input ?: Uri.parse(SharedGgufStoreLogic.canonicalFolderInitialUriString())
            )

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
        if (resultCode == Activity.RESULT_OK) intent?.data else null
}
