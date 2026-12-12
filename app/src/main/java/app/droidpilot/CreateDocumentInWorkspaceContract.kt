package app.droidpilot

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.result.contract.ActivityResultContract

data class WorkspaceDownloadRequest(
    val fileName: String,
    val mimeType: String,
    val initialTreeUri: Uri?
)

class CreateDocumentInWorkspaceContract : ActivityResultContract<WorkspaceDownloadRequest, Uri?>() {
    override fun createIntent(context: android.content.Context, input: WorkspaceDownloadRequest): Intent {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(input.mimeType.ifBlank { "*/*" })
            .putExtra(Intent.EXTRA_TITLE, input.fileName)
        input.initialTreeUri?.let { treeUri ->
            runCatching {
                val documentId = DocumentsContract.getTreeDocumentId(treeUri)
                DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId)
            }.getOrNull()?.let { intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI, it) }
        }
        return intent
    }

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
        if (resultCode == android.app.Activity.RESULT_OK) intent?.data else null
}
