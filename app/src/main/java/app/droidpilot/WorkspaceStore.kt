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

    /** Reads a workspace file with a hard size limit. */
    fun readBytes(itemUri: String, maxBytes: Int = 20 * 1024 * 1024): ByteArray {
        val target = node(itemUri) ?: error("Файл больше не находится в рабочей папке")
        require(!target.isDirectory) { "Это папка" }
        val input = context.contentResolver.openInputStream(target.uri) ?: error("Не удалось открыть файл")
        return input.use { stream ->
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                total += count
                require(total <= maxBytes) { "Файл больше ${maxBytes / (1024 * 1024)} МБ" }
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        }
    }

    /** Creates a subfolder in the root or in [directoryUri]. */
    fun createFolder(directoryUri: String?, name: String): String {
        val clean = validateName(name)
        val directory = (if (directoryUri == null) root() else DocumentFile.fromSingleUri(context, Uri.parse(directoryUri)))
            ?: error("Папка не выбрана")
        check(directory.canWrite()) { "Нет доступа на запись в эту папку" }
        require(directory.listFiles().none { it.isDirectory && it.name.equals(clean, ignoreCase = true) }) {
            "Папка «$clean» уже существует"
        }
        val created = directory.createDirectory(clean) ?: error("Не удалось создать папку")
        return created.name ?: clean
    }

    fun rename(itemUri: String, newName: String): String {
        val clean = validateName(newName)
        val target = node(itemUri) ?: error("Файл больше не находится в рабочей папке")
        check(target.renameTo(clean)) { "Не удалось переименовать. Возможно, имя уже занято." }
        return clean
    }

    private fun validateName(name: String): String {
        val clean = name.trim()
        require(clean.isNotEmpty() && clean.length <= 120) { "Имя должно содержать от 1 до 120 символов" }
        require(!clean.contains('/') && !clean.contains('\\') && clean != "." && clean != "..") {
            "Имя не должно содержать / и .."
        }
        return clean
    }

    private fun node(uri: String): DocumentFile? {
        val rootUri = settings.read().workspaceTreeUri
        if (rootUri == uri) return root()
        return DocumentFile.fromSingleUri(context, Uri.parse(uri))
    }
}
