package app.droidpilot

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.StatFs
import com.google.gson.JsonParser
import dev.ffmpegkit.llama.Llama
import dev.ffmpegkit.llama.LlamaConfig
import dev.ffmpegkit.llama.LlamaModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

const val LOCAL_PROVIDER_ID = "local-device"

data class InstalledLocalModel(
    val id: String,
    val repoId: String,
    val fileName: String,
    val sizeBytes: Long,
    val quant: String,
    val path: String
)

class LocalModelStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("local_models", Context.MODE_PRIVATE)
    private val dir = File(appContext.filesDir, "local_models").apply { mkdirs() }

    fun directory(): File = dir

    fun selectedId(): String? = prefs.getString("selected", null)

    fun select(id: String?) {
        prefs.edit().putString("selected", id).apply()
    }

    fun listInstalled(): List<InstalledLocalModel> = dir.listFiles { file -> file.isFile && file.extension == "gguf" }
        .orEmpty()
        .mapNotNull { file ->
            val id = file.nameWithoutExtension
            val meta = prefs.getString("meta_$id", null) ?: return@mapNotNull null
            val parsed = runCatching { JsonParser.parseString(meta).asJsonObject }.getOrNull() ?: return@mapNotNull null
            InstalledLocalModel(
                id = id,
                repoId = parsed.get("repoId")?.asString.orEmpty(),
                fileName = parsed.get("fileName")?.asString ?: file.name,
                sizeBytes = file.length(),
                quant = parsed.get("quant")?.asString ?: LocalModelPolicy.detectQuant(file.name),
                path = file.absolutePath
            )
        }
        .sortedBy { it.fileName.lowercase() }

    fun installedFor(repoId: String, fileName: String): InstalledLocalModel? =
        listInstalled().firstOrNull { it.repoId == repoId && it.fileName == fileName }

    fun targetFile(repoId: String, fileName: String): File = File(dir, idFor(repoId, fileName) + ".gguf")

    fun registerDownloaded(repoId: String, fileName: String, quant: String): InstalledLocalModel {
        val file = targetFile(repoId, fileName)
        val id = file.nameWithoutExtension
        val meta = JSONObject().apply {
            put("repoId", repoId)
            put("fileName", fileName)
            put("quant", quant)
        }.toString()
        prefs.edit().putString("meta_$id", meta).apply()
        return InstalledLocalModel(id, repoId, fileName, file.length(), quant, file.absolutePath)
    }

    fun delete(id: String) {
        val removed = File(dir, "$id.gguf")
        LocalModelRuntime.release(removed.absolutePath)
        removed.delete()
        File(dir, "$id.gguf.part").delete()
        prefs.edit().remove("meta_$id").apply()
        if (selectedId() == id) select(null)
    }

    private fun idFor(repoId: String, fileName: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest((repoId + "/" + fileName).toByteArray(Charsets.UTF_8))
        return digest.take(10).joinToString("") { "%02x".format(it) }
    }
}

object DeviceProfiler {
    fun profile(context: Context, freeStorageBytes: Long = -1L): DeviceProfile {
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memory = ActivityManager.MemoryInfo().also { activityManager.getMemoryInfo(it) }
        val free = if (freeStorageBytes >= 0) freeStorageBytes else runCatching {
            StatFs(context.filesDir.path).availableBytes
        }.getOrDefault(0L)
        return DeviceProfile(
            totalRamBytes = memory.totalMem,
            availableRamBytes = memory.availMem,
            freeStorageBytes = free,
            cpuCores = Runtime.getRuntime().availableProcessors(),
            supportedAbis = Build.SUPPORTED_ABIS.toList()
        )
    }
}

object HuggingFaceCatalog {
    private const val API = "https://huggingface.co/api/models"
    private const val MAX_RESULTS = 8
    private const val MAX_RESPONSE_BYTES = 4 * 1024 * 1024
    private const val MAX_REDIRECTS = 5
    private const val MAX_MODEL_BYTES = 12L * 1024L * 1024L * 1024L

    fun searchUrl(query: String, limit: Int = MAX_RESULTS): String =
        "$API?search=" + URLEncoder.encode(query.trim().ifBlank { "gguf" }, "UTF-8") +
            "&filter=gguf&sort=downloads&direction=-1&limit=$limit&full=true"

    fun modelInfoUrl(repoId: String): String =
        "$API/" + repoId.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") } + "?blobs=true"

    fun downloadUrl(repoId: String, fileName: String): String =
        "https://huggingface.co/" + repoId.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") } +
            "/resolve/main/" + fileName.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") } + "?download=true"

    /** Returns only files that pass [LocalModelPolicy.compatibility] for the given device. */
    fun compatibleFiles(query: String, device: DeviceProfile): List<Pair<ModelFileInfo, ModelCompatibility>> {
        val repos = LocalModelPolicy.parseSearchResults(getText(searchUrl(query))).take(MAX_RESULTS)
        val result = mutableListOf<Pair<ModelFileInfo, ModelCompatibility>>()
        repos.forEach { (repoId, _) ->
            val info = runCatching { getText(modelInfoUrl(repoId)) }.getOrNull() ?: return@forEach
            LocalModelPolicy.parseModelFiles(info, repoId).forEach { file ->
                val compatibility = LocalModelPolicy.compatibility(file, device)
                if (compatibility.compatible) result += file to compatibility
            }
        }
        return result.sortedWith(compareBy<Pair<ModelFileInfo, ModelCompatibility>> { it.first.sizeBytes }).take(30)
    }

    /** Blocking download with manual HTTPS redirects, resume of a partial file and SHA-256 check. */
    fun download(file: ModelFileInfo, destination: File, onProgress: (Long, Long) -> Unit) {
        require(file.sizeBytes in 1..MAX_MODEL_BYTES) { "Недопустимый размер файла модели" }
        destination.parentFile?.mkdirs()
        val part = File(destination.absolutePath + ".part")
        var current = downloadUrl(file.repoId, file.fileName)
        var lastConnection: HttpURLConnection? = null
        try {
            var response: HttpURLConnection? = null
            for (redirect in 0..MAX_REDIRECTS) {
                require(isAllowedDownloadUrl(current)) { "Сервер перенаправил загрузку на недопустимый адрес" }
                val existing = if (part.exists()) part.length() else 0L
                val candidate = (URL(current).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 20_000
                    readTimeout = 60_000
                    instanceFollowRedirects = false
                    setRequestProperty("Accept", "*/*")
                    if (existing > 0) setRequestProperty("Range", "bytes=$existing-")
                }
                lastConnection = candidate
                val status = candidate.responseCode
                if (status in 300..399) {
                    val location = candidate.getHeaderField("Location")?.trim().orEmpty()
                    candidate.disconnect()
                    require(location.isNotEmpty()) { "Сервер вернул пустое перенаправление" }
                    current = runCatching { URL(URL(current), location).toString() }.getOrElse { error("Некорректное перенаправление") }
                    continue
                }
                if (status == 416 && existing == file.sizeBytes) {
                    candidate.disconnect()
                    verifyAndFinish(file, part, destination)
                    onProgress(file.sizeBytes, file.sizeBytes)
                    return
                }
                require(status == 200 || status == 206) { "Не удалось скачать модель (HTTP $status)" }
                response = candidate
                break
            }
            val active = response ?: error("Слишком много перенаправлений при загрузке модели")
            val total = file.sizeBytes
            val existing = if (part.exists()) part.length() else 0L
            val append = active.responseCode == 206 && existing in 1 until total
            active.inputStream.use { input ->
                java.io.FileOutputStream(part, append).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var downloaded = if (append) existing else 0L
                    onProgress(downloaded, total)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        downloaded += count
                        require(downloaded <= MAX_MODEL_BYTES) { "Файл модели оказался слишком большим" }
                        output.write(buffer, 0, count)
                        onProgress(downloaded, total)
                    }
                    check(downloaded == total) { "Загрузка неполная: получено $downloaded байт из $total" }
                }
            }
            verifyAndFinish(file, part, destination)
        } finally {
            lastConnection?.disconnect()
        }
    }

    private fun verifyAndFinish(file: ModelFileInfo, part: File, destination: File) {
        check(part.length() == file.sizeBytes) { "Загрузка неполная: ${part.length()} из ${file.sizeBytes} байт" }
        val expected = file.sha256?.lowercase()?.takeIf { it.matches(Regex("[0-9a-f]{64}")) }
        if (expected != null) {
            val actual = sha256Of(part)
            if (actual != expected) {
                part.delete()
                error("Файл модели повреждён: контрольная сумма не совпала. Скачайте заново.")
            }
        }
        check(part.renameTo(destination)) { "Не удалось сохранить файл модели" }
    }

    private fun sha256Of(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun isAllowedDownloadUrl(value: String): Boolean = runCatching {
        val url = URL(value)
        if (!url.protocol.equals("https", ignoreCase = true)) return@runCatching false
        val host = url.host.lowercase()
        host == "huggingface.co" || host == "hf.co" || host.endsWith(".hf.co") || host == "cdn-lfs.huggingface.co"
    }.getOrDefault(false)

    private fun getText(url: String): String {
        var connection: HttpURLConnection? = null
        try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15_000
                readTimeout = 25_000
                instanceFollowRedirects = false
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "DroidPilot")
            }
            val status = connection.responseCode
            require(status in 200..299) { "Hugging Face вернул HTTP $status" }
            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                val output = StringBuilder()
                val buffer = CharArray(8192)
                while (true) {
                    val count = reader.read(buffer)
                    if (count < 0) break
                    output.append(buffer, 0, count)
                    require(output.length <= MAX_RESPONSE_BYTES) { "Ответ Hugging Face слишком большой" }
                }
                output.toString()
            }
            return body
        } finally {
            connection?.disconnect()
        }
    }
}

data class LocalCompletion(
    val text: String,
    val tokensGenerated: Int,
    val tokensPerSecond: Float
)

object LocalModelRuntime {
    private var loaded: LlamaModel? = null
    private var loadedPath: String? = null
    private var loadedContextSize: Int? = null
    private val stateLock = Any()
    private val generationMutex = Mutex()

    /** Blocking generation on a background thread. */
    suspend fun complete(
        modelPath: String,
        systemPrompt: String,
        prompt: String,
        maxTokens: Int = 512,
        contextSize: Int = 2048
    ): LocalCompletion =
        withContext(Dispatchers.IO) {
            generationMutex.withLock {
                try {
                    val cached = synchronized(stateLock) {
                        loaded.takeIf { loadedPath == modelPath && loadedContextSize == contextSize }
                    }
                    val model = cached ?: run {
                        releaseAll()
                        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
                        val fresh = Llama.loadModel(modelPath, LlamaConfig(contextSize = contextSize, threads = threads))
                        synchronized(stateLock) {
                            loaded = fresh
                            loadedPath = modelPath
                            loadedContextSize = contextSize
                        }
                        fresh
                    }
                    val result = Llama.complete(model, prompt, systemPrompt, maxTokens)
                    LocalCompletion(
                        text = result.text.trim().ifBlank { "Модель не вернула текст." },
                        tokensGenerated = result.tokensGenerated,
                        tokensPerSecond = result.tokensPerSecond
                    )
                } catch (error: OutOfMemoryError) {
                    releaseAll()
                    error("Не хватило памяти для локальной модели. Выберите файл меньше или закройте другие приложения.")
                } catch (error: Throwable) {
                    releaseAll()
                    throw IllegalStateException(error.message ?: "Локальная модель не смогла запуститься", error)
                }
            }
        }

    fun release(modelPath: String) {
        synchronized(stateLock) {
            if (loadedPath == modelPath) releaseLocked()
        }
    }

    fun releaseAll() {
        synchronized(stateLock) { releaseLocked() }
    }

    private fun releaseLocked() {
        loaded?.let { runCatching { Llama.releaseModel(it) } }
        loaded = null
        loadedPath = null
        loadedContextSize = null
    }
}
