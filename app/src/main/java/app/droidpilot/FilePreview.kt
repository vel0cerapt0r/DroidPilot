package app.droidpilot

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.Handler
import android.os.ParcelFileDescriptor
import android.os.IBinder
import android.os.Looper
import android.os.Messenger
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicReference

/** Title and source of a runnable Python program shown in its own window. */
internal data class ProgramPreview(val title: String, val code: String)

/** Content prepared for the visual preview window of a generated file. */
internal data class VisualPreviewContent(
    val html: String? = null,
    val markdownSource: String? = null,
    val bitmap: Bitmap? = null,
    val text: String? = null,
    val note: String? = null,
    val python: Boolean = false,
    val message: String? = null
)

/** Converts simple Markdown to a styled HTML page for the preview window. */
object MarkdownPreview {
    fun toHtml(markdown: String, dark: Boolean = false): String {
        fun inline(escaped: String): String = escaped
            .replace(Regex("\\*\\*([^*]+)\\*\\*"), "<strong>$1</strong>")
            .replace(Regex("`([^`]+)`"), "<code>$1</code>")
            .replace(Regex("\\[([^\\]]+)\\]\\((https?://[^\\s)\"]+)\\)"), "<a href=\"$2\">$1</a>")

        val body = StringBuilder()
        var inCode = false
        var inList = false
        fun closeList() {
            if (inList) {
                body.append("</ul>\n")
                inList = false
            }
        }
        markdown.lineSequence().forEach { rawLine ->
            val line = rawLine.trimEnd()
            if (line.trimStart().startsWith("```")) {
                closeList()
                if (inCode) body.append("</code></pre>\n") else body.append("<pre><code>")
                inCode = !inCode
                return@forEach
            }
            if (inCode) {
                body.append(escapeHtml(rawLine)).append('\n')
                return@forEach
            }
            val trimmed = line.trim()
            if (trimmed.isEmpty()) {
                closeList()
                return@forEach
            }
            val heading = Regex("^(#{1,6})\\s+(.*)$").find(trimmed)
            if (heading != null) {
                closeList()
                val level = heading.groupValues[1].length
                body.append("<h$level>").append(inline(escapeHtml(heading.groupValues[2]))).append("</h$level>\n")
                return@forEach
            }
            val bullet = Regex("^[-*]\\s+(.*)$").find(trimmed)
            if (bullet != null) {
                if (!inList) {
                    body.append("<ul>\n")
                    inList = true
                }
                body.append("<li>").append(inline(escapeHtml(bullet.groupValues[1]))).append("</li>\n")
                return@forEach
            }
            closeList()
            body.append("<p>").append(inline(escapeHtml(trimmed))).append("</p>\n")
        }
        closeList()
        if (inCode) body.append("</code></pre>\n")
        val colors = if (dark) {
            "body{color:#e5eef2;background:#101820}pre{background:#243440}a{color:#80cbc4}"
        } else {
            "body{color:#17232d;background:#ffffff}pre{background:#f1f5f8}a{color:#00695c}"
        }
        return """
            <!DOCTYPE html><html><head><meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1">
            <style>
            body{font-family:sans-serif;font-size:16px;line-height:1.5;padding:8px 12px;word-wrap:break-word}
            h1,h2,h3,h4,h5,h6{line-height:1.25}
            pre{padding:10px;border-radius:8px;overflow-x:auto;font-size:13px}
            code{font-family:monospace}
            $colors
            </style></head><body>
        """.trimIndent() + body.toString() + "</body></html>"
    }

    private fun escapeHtml(value: String): String = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
}

internal object FilePreviewLoader {
    private val ARCHIVE_EXTENSIONS = setOf("docx", "xlsx", "pptx", "odt", "ods", "odp", "epub", "zip")

    fun load(context: Context, store: GeneratedFileStore, file: GeneratedFileRef): VisualPreviewContent =
        loadBytes(context, file.fileName, file.mimeType, store.readBytes(file))

    /** Builds preview content from raw bytes, used for generated files and workspace files. */
    fun loadBytes(context: Context, fileName: String, mimeType: String, bytes: ByteArray): VisualPreviewContent {
        val name = fileName.lowercase()
        val extension = name.substringAfterLast('.', "")
        val mime = mimeType.lowercase()
        return when {
            extension in setOf("html", "htm") || mime == "text/html" -> {
                VisualPreviewContent(html = bytes.toString(Charsets.UTF_8))
            }
            extension in setOf("md", "markdown") || mime == "text/markdown" -> {
                VisualPreviewContent(markdownSource = bytes.toString(Charsets.UTF_8))
            }
            extension == "py" || mime.contains("python") -> {
                VisualPreviewContent(text = bytes.toString(Charsets.UTF_8), python = true)
            }
            mime.startsWith("image/") -> {
                val bitmap = decodeImage(bytes) ?: return VisualPreviewContent(message = "Не удалось прочитать изображение.")
                VisualPreviewContent(bitmap = bitmap)
            }
            extension == "pdf" || mime == "application/pdf" -> {
                val bitmap = renderPdf(context, bytes) ?: return VisualPreviewContent(message = "Не удалось прочитать PDF.")
                VisualPreviewContent(bitmap = bitmap, note = "Показана первая страница PDF. Для всех страниц откройте файл в приложении.")
            }
            extension == "rtf" || mime.contains("rtf") -> {
                VisualPreviewContent(text = ChatAttachmentReader.extractRtfText(bytes))
            }
            extension in ARCHIVE_EXTENSIONS -> {
                val temp = File(File(context.cacheDir, "generated_preview").apply { mkdirs() }, "preview_${System.nanoTime()}.$extension")
                try {
                    temp.writeBytes(bytes)
                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", temp)
                    val extracted = ChatAttachmentReader.read(context, uri).extractedText
                    if (extracted.isNullOrBlank()) VisualPreviewContent(message = "В документе не найден текст для предпросмотра. Откройте файл в приложении.")
                    else VisualPreviewContent(text = extracted)
                } finally {
                    temp.delete()
                }
            }
            extension in setOf("txt", "csv", "json", "xml", "yaml", "yml", "sql", "log", "js", "css", "ts", "kt", "java", "sh") ||
                mime.startsWith("text/") || mime.contains("json") || mime.contains("xml") || mime.contains("yaml") || mime.contains("javascript") -> {
                VisualPreviewContent(text = bytes.toString(Charsets.UTF_8).take(200_000))
            }
            else -> {
                val textual = mime.startsWith("text/") || mime.contains("json") || mime.contains("xml")
                if (textual) VisualPreviewContent(text = bytes.toString(Charsets.UTF_8).take(200_000))
                else VisualPreviewContent(message = "Встроенный предпросмотр для этого формата недоступен. Откройте файл в приложении или скачайте его.")
            }
        }
    }

    private fun decodeImage(bytes: ByteArray): Bitmap? = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)

    private fun renderPdf(context: Context, bytes: ByteArray): Bitmap? {
        val directory = File(context.cacheDir, "generated_preview").apply { mkdirs() }
        val temp = File.createTempFile("droidpilot-preview-", ".pdf", directory)
        return try {
            temp.writeBytes(bytes)
            ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                PdfRenderer(descriptor).use { renderer ->
                    if (renderer.pageCount == 0) return null
                    renderer.openPage(0).use { page ->
                        val scale = minOf(2.5f, 1800f / page.width.toFloat())
                        val bitmap = Bitmap.createBitmap(
                            (page.width * scale).toInt().coerceAtLeast(1),
                            (page.height * scale).toInt().coerceAtLeast(1),
                            Bitmap.Config.ARGB_8888
                        )
                        Canvas(bitmap).drawColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bitmap
                    }
                }
            }
        } finally {
            temp.delete()
        }
    }
}

/** Renders HTML (programs, sites, Markdown) in its own window. Can match the theme and block network access. */
@Composable
internal fun HtmlWebView(
    html: String,
    modifier: Modifier = Modifier,
    darkTheme: Boolean = false,
    blockNetwork: Boolean = true
) {
    AndroidView(
        modifier = modifier,
        factory = { context ->
            WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.blockNetworkLoads = blockNetwork
                setBackgroundColor(if (darkTheme) android.graphics.Color.parseColor("#101820") else android.graphics.Color.WHITE)
                webViewClient = WebViewClient()
                loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
            }
        },
        update = { view ->
            val state = Triple(html, darkTheme, blockNetwork)
            if (view.tag != state) {
                view.tag = state
                view.settings.blockNetworkLoads = blockNetwork
                view.setBackgroundColor(if (darkTheme) android.graphics.Color.parseColor("#101820") else android.graphics.Color.WHITE)
                view.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
            }
        }
    )
}

/** Shared visual body for generated and workspace file preview windows. */
@Composable
private fun PreviewBody(
    content: VisualPreviewContent?,
    loading: Boolean,
    error: String?,
    fileName: String,
    darkTheme: Boolean,
    blockNetwork: Boolean,
    onRunPython: ((ProgramPreview) -> Unit)?,
    modifier: Modifier = Modifier
) {
    Box(modifier.fillMaxWidth()) {
        val current = content
        when {
            loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
            error != null -> Text(error, color = MaterialTheme.colorScheme.error)
            current == null -> Text("Предпросмотр недоступен.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            current.html != null -> HtmlWebView(current.html, Modifier.fillMaxSize(), darkTheme, blockNetwork)
            current.markdownSource != null -> HtmlWebView(MarkdownPreview.toHtml(current.markdownSource, darkTheme), Modifier.fillMaxSize(), darkTheme, blockNetwork)
            current.bitmap != null -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Image(
                    bitmap = current.bitmap.asImageBitmap(),
                    contentDescription = "Предпросмотр $fileName",
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentScale = ContentScale.Fit
                )
                current.note?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            current.text != null -> Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (current.python && onRunPython != null) {
                    Button(onClick = {
                        val program = ProgramPreview(fileName, current.text)
                        onRunPython(program)
                    }) { Text("Запустить в окне") }
                }
                SelectionContainer {
                    Text(
                        current.text,
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = if (current.python) FontFamily.Monospace else FontFamily.Default
                    )
                }
            }
            else -> Text(
                current.message ?: "Предпросмотр недоступен.",
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * Full-screen visual preview of a generated file: HTML sites and programs render as a page,
 * images and PDF pages as pictures, documents as text. The window closes with its own button
 * or Back; it never replaces the chat.
 */
@Composable
internal fun GeneratedFilePreviewDialog(
    store: GeneratedFileStore,
    file: GeneratedFileRef,
    onDismiss: () -> Unit,
    onDownload: () -> Unit,
    onRunPython: ((ProgramPreview) -> Unit)? = null
) {
    val context = LocalContext.current
    var content by remember(file.id) { mutableStateOf<VisualPreviewContent?>(null) }
    var error by remember(file.id) { mutableStateOf<String?>(null) }
    var loading by remember(file.id) { mutableStateOf(true) }
    var blockNetwork by remember(file.id) { mutableStateOf(true) }
    val darkTheme = MaterialTheme.colorScheme.background.luminance() < 0.5f

    LaunchedEffect(file.id) {
        loading = true
        error = null
        runCatching { withContext(Dispatchers.IO) { FilePreviewLoader.load(context, store, file) } }
            .onSuccess { content = it }
            .onFailure { error = it.message ?: "Не удалось открыть предпросмотр" }
        loading = false
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(file.fileName, style = MaterialTheme.typography.titleMedium, maxLines = 2, modifier = Modifier.weight(1f))
                    TextButton(onClick = { blockNetwork = !blockNetwork }) {
                        Text(if (blockNetwork) "Сеть: выкл" else "Сеть: вкл")
                    }
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, contentDescription = "Закрыть окно") }
                }
                PreviewBody(
                    content = content,
                    loading = loading,
                    error = error,
                    fileName = file.fileName,
                    darkTheme = darkTheme,
                    blockNetwork = blockNetwork,
                    onRunPython = onRunPython?.let { runner ->
                        { program -> onDismiss(); runner(program) }
                    },
                    modifier = Modifier.weight(1f)
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(onClick = {
                        runCatching { store.openWithViewer(context, file) }
                    }) { Text("В приложении") }
                    TextButton(onClick = {
                        runCatching { store.shareFile(context, file) }
                    }) { Text("Поделиться") }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { onDismiss(); onDownload() }) { Text("Скачать") }
                    Button(onClick = onDismiss) { Text("Закрыть") }
                }
            }
        }
    }
}

/** Visual preview window for a file from the user's workspace folder. */
@Composable
internal fun WorkspaceFilePreviewDialog(
    fileName: String,
    mimeType: String,
    loadBytes: () -> ByteArray,
    onDismiss: () -> Unit,
    onOpenWithApp: () -> Unit
) {
    val context = LocalContext.current
    var content by remember(fileName) { mutableStateOf<VisualPreviewContent?>(null) }
    var error by remember(fileName) { mutableStateOf<String?>(null) }
    var loading by remember(fileName) { mutableStateOf(true) }
    var blockNetwork by remember(fileName) { mutableStateOf(true) }
    val darkTheme = MaterialTheme.colorScheme.background.luminance() < 0.5f

    LaunchedEffect(fileName) {
        loading = true
        error = null
        runCatching { withContext(Dispatchers.IO) { FilePreviewLoader.loadBytes(context, fileName, mimeType, loadBytes()) } }
            .onSuccess { content = it }
            .onFailure { error = it.message ?: "Не удалось открыть предпросмотр" }
        loading = false
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(fileName, style = MaterialTheme.typography.titleMedium, maxLines = 2, modifier = Modifier.weight(1f))
                    TextButton(onClick = { blockNetwork = !blockNetwork }) {
                        Text(if (blockNetwork) "Сеть: выкл" else "Сеть: вкл")
                    }
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, contentDescription = "Закрыть окно") }
                }
                PreviewBody(
                    content = content,
                    loading = loading,
                    error = error,
                    fileName = fileName,
                    darkTheme = darkTheme,
                    blockNetwork = blockNetwork,
                    onRunPython = null,
                    modifier = Modifier.weight(1f)
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(onClick = onOpenWithApp) { Text("В приложении") }
                    Spacer(Modifier.weight(1f))
                    Button(onClick = onDismiss) { Text("Закрыть") }
                }
            }
        }
    }
}

/** Separate window with Python program preview, run button and output. */
@Composable
internal fun ProgramPreviewDialog(
    program: ProgramPreview,
    sandboxRemote: AtomicReference<Messenger?>,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var output by remember(program) { mutableStateOf("Нажмите «Запустить», чтобы выполнить код.") }
    var running by remember(program) { mutableStateOf(false) }
    var timeout by remember(program) { mutableIntStateOf(5_000) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(program.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, modifier = Modifier.weight(1f))
                    IconButton(onClick = onDismiss, enabled = !running) { Icon(Icons.Default.Close, contentDescription = "Закрыть окно") }
                }
                Surface(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp)
                ) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(10.dp)) {
                        SelectionContainer {
                            Text(program.code, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Лимит: ${timeout / 1000} сек.", style = MaterialTheme.typography.labelSmall)
                    Slider(
                        value = timeout.toFloat(),
                        onValueChange = { timeout = it.toInt() },
                        valueRange = SandboxPolicy.MIN_TIMEOUT_MS.toFloat()..SandboxPolicy.MAX_TIMEOUT_MS.toFloat(),
                        steps = 13,
                        enabled = !running,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        onClick = {
                            val errors = SandboxPolicy.validate(program.code)
                            if (errors.isNotEmpty()) {
                                output = errors.joinToString()
                            } else {
                                running = true
                                output = "Выполняется…"
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) {
                                        runCatching { SandboxExecutionBridge.execute(sandboxRemote.get(), program.code, timeout) }
                                    }
                                    output = result.getOrElse { it.message ?: "Ошибка выполнения" }
                                    running = false
                                }
                            }
                        },
                        enabled = !running && program.code.isNotBlank(),
                        modifier = Modifier.weight(1f)
                    ) { Text(if (running) "Выполняется…" else "Запустить") }
                    OutlinedButton(onClick = onDismiss, enabled = !running) { Text("Закрыть") }
                }
                Text("Вывод", style = MaterialTheme.typography.labelLarge)
                Surface(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp),
                    color = MaterialTheme.colorScheme.surface,
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp)
                ) {
                    SelectionContainer {
                        Text(
                            output,
                            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(10.dp),
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }
    }
}
