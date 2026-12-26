package app.droidpilot

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile

data class WorkspaceItem(
    val uri: String,
    val name: String,
    val mimeType: String,
    val sizeBytes: Long,
    val isDirectory: Boolean
)

class WorkspaceStore(private val context: Context) {
    private val settings = AppSettingsStore(context)

    fun root(): DocumentFile? {
        val uri = settings.read().workspaceTreeUri?.let(Uri::parse) ?: return null
        return DocumentFile.fromTreeUri(context, uri)
    }

    fun rootName(): String? = root()?.name

    /** Lists the root folder, or the subfolder with [directoryUri] when given. */
    fun list(directoryUri: String? = null): List<WorkspaceItem> {
        val directory = if (directoryUri == null) root()
        else DocumentFile.fromSingleUri(context, Uri.parse(directoryUri))
        return directory?.listFiles().orEmpty()
            .map { file ->
                WorkspaceItem(
                    uri = file.uri.toString(),
                    name = file.name ?: "Без имени",
                    mimeType = file.type ?: if (file.isDirectory) "vnd.android.document/directory" else "application/octet-stream",
                    sizeBytes = file.length(),
                    isDirectory = file.isDirectory
                )
            }
            .sortedWith(compareBy<WorkspaceItem> { !it.isDirectory }.thenBy { it.name.lowercase() })
    }

    fun saveGeneratedFile(file: GeneratedFileRef, bytes: ByteArray): String? {
        val directory = root() ?: return null
        check(directory.canWrite()) { "Нет доступа на запись в рабочую папку. Выберите её заново в настройках." }
        val destination = directory.createFile(file.mimeType, file.fileName)
            ?: error("Не удалось создать файл в рабочей папке")
        try {
            context.contentResolver.openOutputStream(destination.uri, "w")?.use { it.write(bytes) }
                ?: error("Не удалось открыть файл в рабочей папке")
        } catch (error: Exception) {
            destination.delete()
            throw error
        }
        return destination.name ?: file.fileName
    }

    fun delete(itemUri: String): Boolean {
        val target = node(itemUri) ?: return false
        return target.delete()
    }

    fun open(itemUri: String, mimeType: String) {
        val target = node(itemUri) ?: error("Файл больше не находится в рабочей папке")
        require(!target.isDirectory) { "Папку можно открыть в DroidPilot, кнопкой на её строке" }
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(target.uri, mimeType)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(Intent.createChooser(intent, "Открыть файл").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun node(uri: String): DocumentFile? {
        val rootUri = settings.read().workspaceTreeUri
        if (rootUri == uri) return root()
        return DocumentFile.fromSingleUri(context, Uri.parse(uri))
    }
}
