package app.droidpilot

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.CalendarContract
import android.provider.ContactsContract
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.TimeZone

/** Time helpers shared by the calendar integration and its tests. */
object IntegrationDateTime {
    fun parse(value: String, defaultTime: LocalTime = LocalTime.of(9, 0)): Long {
        val text = value.trim()
        text.toLongOrNull()?.let { return it }
        val zone = ZoneId.systemDefault()
        runCatching { return LocalDate.parse(text).atTime(defaultTime).atZone(zone).toInstant().toEpochMilli() }
        runCatching { return LocalDateTime.parse(text.replace(' ', 'T')).atZone(zone).toInstant().toEpochMilli() }
        runCatching { return OffsetDateTime.parse(text).toInstant().toEpochMilli() }
        error("Неверная дата или время: $value. Используйте формат 2026-12-26 10:00.")
    }

    fun format(epochMillis: Long): String =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault()).format(java.time.Instant.ofEpochMilli(epochMillis))
}

/**
 * Operational tools for the built-in integration plugins. A tool is registered only
 * when its plugin is installed and enabled by the user.
 */
object IntegrationTools {
    const val CALENDAR_PLUGIN = "droidpilot.calendar"
    const val CONTACTS_PLUGIN = "droidpilot.contacts"
    const val GMAIL_PLUGIN = "droidpilot.gmail"
    const val DOCUMENTS_PLUGIN = "droidpilot.documents"
    const val GITHUB_PLUGIN = "droidpilot.github"
    const val DOCUMENTS_CREATE_TOOL = "documents.create"

    fun create(
        context: Context,
        enabledPlugins: Set<String>,
        confirmAction: ((String) -> Boolean)? = null
    ): List<McpTool> {
        val tools = mutableListOf<McpTool>()
        if (CALENDAR_PLUGIN in enabledPlugins) tools.addAll(calendarTools(context, confirmAction))
        if (CONTACTS_PLUGIN in enabledPlugins) tools.addAll(contactsTools(context, confirmAction))
        if (DOCUMENTS_PLUGIN in enabledPlugins) tools.addAll(documentTools(context))
        if (GITHUB_PLUGIN in enabledPlugins) tools.addAll(githubTools(context, confirmAction))
        if (GMAIL_PLUGIN in enabledPlugins) tools.addAll(gmailTools(context, confirmAction))
        return tools
    }

    /** Mutating integration tools must be approved by the user before they run. */
    private fun requireConfirmation(confirmAction: ((String) -> Boolean)?, message: String) {
        val approve = confirmAction
            ?: error("Действие требует подтверждения пользователя, но диалог подтверждения недоступен")
        check(approve.invoke(message)) { "Пользователь отклонил действие" }
    }

    // ---------- Calendar ----------

    private fun calendarTools(context: Context, confirmAction: ((String) -> Boolean)?): List<McpTool> = listOf(
        McpTool(
            name = "calendar.list_events",
            description = "List Android calendar events in a time range. Provide from and to as ISO dates or date-times (for example 2026-12-26 or 2026-12-26 10:00).",
            inputSchema = schema(
                mapOf("from" to "string", "to" to "string"),
                listOf("from", "to")
            )
        ) { args ->
            requirePermission(context, Manifest.permission.READ_CALENDAR, "календарю")
            val from = IntegrationDateTime.parse(args.required("from"), LocalTime.MIN)
            val to = IntegrationDateTime.parse(args.required("to"), LocalTime.of(23, 59))
            require(to > from) { "Конец диапазона должен быть позже начала" }
            val cursor = context.contentResolver.query(
                CalendarContract.Events.CONTENT_URI,
                arrayOf(
                    CalendarContract.Events.TITLE,
                    CalendarContract.Events.DTSTART,
                    CalendarContract.Events.DTEND,
                    CalendarContract.Events.ALL_DAY,
                    CalendarContract.Events.EVENT_LOCATION
                ),
                CalendarContract.Events.DTSTART + " >= ? AND " + CalendarContract.Events.DTSTART + " <= ?",
                arrayOf(from.toString(), to.toString()),
                CalendarContract.Events.DTSTART + " ASC"
            ) ?: error("Не удалось прочитать календарь")
            cursor.use {
                val lines = mutableListOf<String>()
                while (it.moveToNext() && lines.size < 60) {
                    val title = it.getString(0)?.ifBlank { "Без названия" } ?: "Без названия"
                    val start = it.getLong(1)
                    val end = if (it.isNull(2)) start else it.getLong(2)
                    val allDay = it.getInt(3) == 1
                    val location = it.getString(4)?.takeIf(String::isNotBlank)
                    val whenText = if (allDay) IntegrationDateTime.format(start).take(10) + " (весь день)"
                    else IntegrationDateTime.format(start) + "–" + IntegrationDateTime.format(end).takeLast(5)
                    lines += "- $whenText · $title" + (location?.let { " · место: $it" } ?: "")
                }
                if (lines.isEmpty()) "Событий в этом диапазоне нет." else lines.joinToString("\n")
            }
        },
        McpTool(
            name = "calendar.add_event",
            description = "Create an event in the primary Android calendar. Provide title, start and optional end (default one hour later), description and location.",
            inputSchema = schema(
                mapOf("title" to "string", "start" to "string", "end" to "string", "description" to "string", "location" to "string"),
                listOf("title", "start")
            )
        ) { args ->
            requirePermission(context, Manifest.permission.WRITE_CALENDAR, "календарю")
            val title = args.required("title").take(300)
            val start = IntegrationDateTime.parse(args.required("start"))
            val end = args.optional("end")?.let { IntegrationDateTime.parse(it) } ?: (start + 60 * 60 * 1000L)
            require(end > start) { "Конец события должен быть позже начала" }
            requireConfirmation(
                confirmAction,
                "Добавить событие в календарь: «$title», ${IntegrationDateTime.format(start)}–${IntegrationDateTime.format(end)}?"
            )
            val calendarId = writableCalendarId(context)
            val values = ContentValues().apply {
                put(CalendarContract.Events.CALENDAR_ID, calendarId)
                put(CalendarContract.Events.TITLE, title)
                put(CalendarContract.Events.DTSTART, start)
                put(CalendarContract.Events.DTEND, end)
                put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
                args.optional("description")?.let { put(CalendarContract.Events.DESCRIPTION, it.take(4000)) }
                args.optional("location")?.let { put(CalendarContract.Events.EVENT_LOCATION, it.take(500)) }
            }
            val uri = context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
                ?: error("Не удалось добавить событие в календарь")
            "Событие создано: $title, ${IntegrationDateTime.format(start)}–${IntegrationDateTime.format(end)} (${uri.lastPathSegment})"
        }
    )

    private fun writableCalendarId(context: Context): Long {
        val cursor = context.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL),
            CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL + " >= ?",
            arrayOf(CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR.toString()),
            CalendarContract.Calendars.IS_PRIMARY + " DESC"
        ) ?: error("Не удалось прочитать список календарей")
        cursor.use {
            if (it.moveToFirst()) return it.getLong(0)
        }
        error("В устройстве нет календаря, доступного для записи")
    }

    // ---------- Contacts ----------

    private fun contactsTools(context: Context, confirmAction: ((String) -> Boolean)?): List<McpTool> = listOf(
        McpTool(
            name = "contacts.search",
            description = "Search phone contacts by name or number and return names, phone numbers and emails.",
            inputSchema = schema(mapOf("query" to "string", "limit" to "integer"), listOf("query"))
        ) { args ->
            requirePermission(context, Manifest.permission.READ_CONTACTS, "контактам")
            val query = args.optional("query").orEmpty().trim()
            val limit = (args.optional("limit")?.toIntOrNull() ?: 10).coerceIn(1, 25)
            val uri = if (query.isBlank()) ContactsContract.Contacts.CONTENT_URI
            else Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_FILTER_URI, Uri.encode(query))
            val resolver = context.contentResolver
            val cursor = resolver.query(
                uri,
                arrayOf(ContactsContract.Contacts._ID, ContactsContract.Contacts.DISPLAY_NAME),
                null, null,
                ContactsContract.Contacts.DISPLAY_NAME + " ASC"
            ) ?: error("Не удалось прочитать контакты")
            val lines = mutableListOf<String>()
            cursor.use {
                while (it.moveToNext() && lines.size < limit) {
                    val id = it.getString(0)
                    val name = it.getString(1)?.ifBlank { "Без имени" } ?: "Без имени"
                    val phones = resolver.query(
                        ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                        arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
                        ContactsContract.CommonDataKinds.Phone.CONTACT_ID + " = ?", arrayOf(id), null
                    )?.use { phoneCursor ->
                        buildList { while (phoneCursor.moveToNext()) add(phoneCursor.getString(0).orEmpty()) }
                    }.orEmpty().filter { number -> number.isNotBlank() }.distinct().take(3)
                    val emails = resolver.query(
                        ContactsContract.CommonDataKinds.Email.CONTENT_URI,
                        arrayOf(ContactsContract.CommonDataKinds.Email.ADDRESS),
                        ContactsContract.CommonDataKinds.Email.CONTACT_ID + " = ?", arrayOf(id), null
                    )?.use { emailCursor ->
                        buildList { while (emailCursor.moveToNext()) add(emailCursor.getString(0).orEmpty()) }
                    }.orEmpty().filter { address -> address.isNotBlank() }.distinct().take(2)
                    lines += "- $name" + (if (phones.isEmpty()) "" else ": " + phones.joinToString(", ")) +
                        (if (emails.isEmpty()) "" else " · " + emails.joinToString(", "))
                }
            }
            if (lines.isEmpty()) "Контакты не найдены." else lines.joinToString("\n")
        },
        McpTool(
            name = "contacts.add",
            description = "Create a new contact on the device with a name and optional phone number and email.",
            inputSchema = schema(mapOf("name" to "string", "phone" to "string", "email" to "string"), listOf("name"))
        ) { args ->
            requirePermission(context, Manifest.permission.WRITE_CONTACTS, "контактам")
            val name = args.required("name").trim().take(200)
            require(name.isNotEmpty()) { "Укажите имя контакта" }
            val phone = args.optional("phone")?.trim().orEmpty()
            val email = args.optional("email")?.trim().orEmpty()
            require(phone.isNotEmpty() || email.isNotEmpty()) { "Укажите телефон или email контакта" }
            requireConfirmation(
                confirmAction,
                "Создать контакт «$name»" + listOfNotNull(phone.takeIf { it.isNotEmpty() }, email.takeIf { it.isNotEmpty() }).joinToString(", ", prefix = ": ") + "?"
            )
            val resolver = context.contentResolver
            val rawUri = resolver.insert(
                ContactsContract.RawContacts.CONTENT_URI,
                ContentValues().apply {
                    put(ContactsContract.RawContacts.ACCOUNT_TYPE, null as String?)
                    put(ContactsContract.RawContacts.ACCOUNT_NAME, null as String?)
                }
            ) ?: error("Не удалось создать контакт")
            val rawId = rawUri.lastPathSegment ?: error("Не удалось создать контакт")
            runCatching {
                val nameValues = ContentValues().apply {
                    put(ContactsContract.Data.RAW_CONTACT_ID, rawId)
                    put(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE)
                    put(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, name)
                }
                resolver.insert(ContactsContract.Data.CONTENT_URI, nameValues)
                if (phone.isNotEmpty()) {
                    resolver.insert(
                        ContactsContract.Data.CONTENT_URI,
                        ContentValues().apply {
                            put(ContactsContract.Data.RAW_CONTACT_ID, rawId)
                            put(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE)
                            put(ContactsContract.CommonDataKinds.Phone.NUMBER, phone)
                            put(ContactsContract.CommonDataKinds.Phone.TYPE, ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE)
                        }
                    )
                }
                if (email.isNotEmpty()) {
                    resolver.insert(
                        ContactsContract.Data.CONTENT_URI,
                        ContentValues().apply {
                            put(ContactsContract.Data.RAW_CONTACT_ID, rawId)
                            put(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE)
                            put(ContactsContract.CommonDataKinds.Email.ADDRESS, email)
                            put(ContactsContract.CommonDataKinds.Email.TYPE, ContactsContract.CommonDataKinds.Email.TYPE_HOME)
                        }
                    )
                }
            }.onFailure {
                runCatching { resolver.delete(rawUri, null, null) }
                throw it
            }
            "Контакт добавлен: $name"
        }
    )

    // ---------- Documents ----------

    private fun documentTools(context: Context): List<McpTool> = listOf(
        McpTool(
            name = "documents.list",
            description = "List files in the user-selected workspace folder (root level).",
            inputSchema = schema(emptyMap(), emptyList())
        ) { _ ->
            val store = WorkspaceStore(context)
            val items = store.list()
            if (store.root() == null) error("Рабочая папка не выбрана. Пользователь может выбрать её в настройках приложения.")
            if (items.isEmpty()) "Рабочая папка пуста." else items.joinToString("\n") { item ->
                val kind = if (item.isDirectory) "папка" else "${item.mimeType} · ${item.sizeBytes / 1024} КБ"
                "- ${item.name} ($kind)"
            }
        },
        McpTool(
            name = "documents.read",
            description = "Read a UTF-8 text document from the root of the workspace folder by file name. For other formats use file tools or ask for text.",
            inputSchema = schema(mapOf("fileName" to "string"), listOf("fileName"))
        ) { args ->
            val fileName = args.required("fileName").trim()
            val item = WorkspaceStore(context).list().firstOrNull { !it.isDirectory && it.name.equals(fileName, ignoreCase = true) }
                ?: error("Файл «$fileName» не найден в корне рабочей папки")
            val extension = item.name.substringAfterLast('.', "").lowercase()
            require(extension in TEXT_EXTENSIONS || item.mimeType.startsWith("text/")) {
                "Чтение поддерживается только для текстовых файлов (txt, md, csv, json, xml, html, py, yaml, sql)."
            }
            val text = context.contentResolver.openInputStream(Uri.parse(item.uri))?.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= 2 * 1024 * 1024) { "Файл слишком большой для чтения" }
                    output.write(buffer, 0, count)
                }
                output.toByteArray().toString(Charsets.UTF_8)
            } ?: error("Не удалось открыть файл «$fileName»")
            text.take(20_000).ifBlank { "Файл пуст." }
        },
        McpTool(
            name = DOCUMENTS_CREATE_TOOL,
            description = "Create a text document in the workspace folder and show it to the user with preview and download actions. Provide fileName, content and optional mimeType.",
            inputSchema = schema(mapOf("fileName" to "string", "content" to "string", "mimeType" to "string"), listOf("fileName", "content"))
        ) { args ->
            val fileName = args.required("fileName").trim()
            val content = args.required("content")
            val bytes = content.toByteArray(Charsets.UTF_8)
            require(bytes.size <= GeneratedFilePolicy.MAX_FILE_BYTES) { "Документ больше 20 МБ" }
            val mimeType = args.optional("mimeType")?.trim()?.takeIf(String::isNotEmpty) ?: mimeForName(fileName)
            val ref = GeneratedFileStore(context).create(fileName, mimeType, bytes)
            val saved = runCatching { WorkspaceStore(context).saveGeneratedFile(ref, bytes) }
            val note = saved.fold(
                onSuccess = { name -> if (name == null) "Рабочая папка не выбрана; файл доступен в чате." else "Копия сохранена в рабочую папку: $name." },
                onFailure = { "Файл доступен в чате, но копирование в рабочую папку не удалось: ${it.message ?: "ошибка доступа"}." }
            )
            GeneratedFileMcpTools.REF_PREFIX + Gson().toJson(ref) + "\n$note Документ показан пользователю с действиями предпросмотра и скачивания."
        }
    )

    private val TEXT_EXTENSIONS = setOf("txt", "md", "csv", "json", "xml", "html", "htm", "py", "yaml", "yml", "sql", "log")

    internal fun mimeForName(fileName: String): String = when (fileName.substringAfterLast('.', "").lowercase()) {
        "html", "htm" -> "text/html"
        "md", "markdown" -> "text/markdown"
        "txt", "log" -> "text/plain"
        "csv" -> "text/csv"
        "json" -> "application/json"
        "xml" -> "application/xml"
        "py" -> "text/x-python"
        "yaml", "yml" -> "application/yaml"
        "sql" -> "application/sql"
        "pdf" -> "application/pdf"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        "svg" -> "image/svg+xml"
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        "odt" -> "application/vnd.oasis.opendocument.text"
        "ods" -> "application/vnd.oasis.opendocument.spreadsheet"
        "odp" -> "application/vnd.oasis.opendocument.presentation"
        "rtf" -> "application/rtf"
        "epub" -> "application/epub+zip"
        "zip" -> "application/zip"
        "js" -> "text/javascript"
        "css" -> "text/css"
        else -> "text/plain"
    }

    // ---------- GitHub ----------

    private fun githubTools(context: Context, confirmAction: ((String) -> Boolean)?): List<McpTool> = listOf(
        McpTool(
            name = "github.get_file",
            description = "Read a text file from a GitHub repository. Provide owner, repo, path and optional ref (branch, tag or commit).",
            inputSchema = schema(mapOf("owner" to "string", "repo" to "string", "path" to "string", "ref" to "string"), listOf("owner", "repo", "path"))
        ) { args ->
            val token = githubToken(context)
            val owner = validOwner(args.required("owner"))
            val repo = validRepo(args.required("repo"))
            val path = validRepoPath(args.required("path"))
            val ref = args.optional("ref")?.trim()?.takeIf(String::isNotEmpty)
            val url = "https://api.github.com/repos/$owner/$repo/contents/${encodePath(path)}" +
                (ref?.let { "?ref=" + URLEncoder.encode(it, "UTF-8") } ?: "")
            val reply = httpRequest("GET", url, githubHeaders(token))
            check(reply.status in 200..299) { githubError(reply) }
            val item = JsonParser.parseString(reply.body).let { root ->
                if (root.isJsonArray) root.asJsonArray.firstOrNull()?.asJsonObject else root.asJsonObject
            } ?: error("Файл не найден")
            require(item.get("type")?.asString == "file") { "Указан не файл, а каталог или ссылка" }
            val encoded = item.get("content")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
            val bytes = runCatching { Base64.getMimeDecoder().decode(encoded) }.getOrElse { ByteArray(0) }
            val text = bytes.toString(Charsets.UTF_8)
            "Файл $path (${item.get("size")?.asLong ?: bytes.size.toLong()} байт):\n" + text.take(20_000)
        },
        McpTool(
            name = "github.put_file",
            description = "Create or update a text file in a GitHub repository. Provide owner, repo, path, content, commit message and optional branch.",
            inputSchema = schema(
                mapOf("owner" to "string", "repo" to "string", "path" to "string", "content" to "string", "message" to "string", "branch" to "string"),
                listOf("owner", "repo", "path", "content", "message")
            )
        ) { args ->
            val token = githubToken(context)
            val owner = validOwner(args.required("owner"))
            val repo = validRepo(args.required("repo"))
            val path = validRepoPath(args.required("path"))
            val content = args.required("content")
            require(content.toByteArray(Charsets.UTF_8).size <= 2 * 1024 * 1024) { "Файл больше 2 МБ" }
            val message = args.optional("message")?.takeIf(String::isNotBlank) ?: "Update $path from DroidPilot"
            val branch = args.optional("branch")?.trim()?.takeIf(String::isNotEmpty)
            requireConfirmation(
                confirmAction,
                "Записать файл «$path» (${content.length} символов) в GitHub-репозиторий $owner/$repo" +
                    (branch?.let { " (ветка $it)" } ?: "") + ". Коммит: «${message.take(120)}»?"
            )
            val baseUrl = "https://api.github.com/repos/$owner/$repo/contents/${encodePath(path)}"
            val existing = httpRequest("GET", baseUrl + (branch?.let { "?ref=" + URLEncoder.encode(it, "UTF-8") } ?: ""), githubHeaders(token))
            val sha = if (existing.status in 200..299) {
                runCatching {
                    val root = JsonParser.parseString(existing.body)
                    (if (root.isJsonArray) root.asJsonArray.firstOrNull()?.asJsonObject else root.asJsonObject)
                        ?.get("sha")?.takeIf { it.isJsonPrimitive }?.asString
                }.getOrNull()
            } else null
            val payload = JsonObject().apply {
                addProperty("message", message)
                addProperty("content", Base64.getEncoder().encodeToString(content.toByteArray(Charsets.UTF_8)))
                sha?.let { addProperty("sha", it) }
                branch?.let { addProperty("branch", it) }
            }
            val reply = httpRequest("PUT", baseUrl, githubHeaders(token), payload.toString())
            if (reply.status !in 200..299) {
                val detail = githubError(reply)
                if (existing.status in 200..299 && sha == null) error("Файл уже существует и не может быть обновлён автоматически: $detail")
                error(detail)
            }
            val root = runCatching { JsonParser.parseString(reply.body).asJsonObject }.getOrNull()
            val commitSha = root?.getAsJsonObject("commit")?.get("sha")?.asString?.take(7)
            val htmlUrl = root?.getAsJsonObject("commit")?.get("html_url")?.asString
            "Файл $path сохранён в $owner/$repo" + (branch?.let { " (ветка $it)" } ?: "") +
                (commitSha?.let { ", коммит $it" } ?: "") + (htmlUrl?.let { " · $it" } ?: "")
        },
        McpTool(
            name = "github.list_issues",
            description = "List issues of a GitHub repository. Provide owner, repo and optional state (open, closed or all).",
            inputSchema = schema(mapOf("owner" to "string", "repo" to "string", "state" to "string"), listOf("owner", "repo"))
        ) { args ->
            val token = githubToken(context)
            val owner = validOwner(args.required("owner"))
            val repo = validRepo(args.required("repo"))
            val state = (args.optional("state") ?: "open").lowercase().takeIf { it in setOf("open", "closed", "all") } ?: "open"
            val reply = httpRequest(
                "GET",
                "https://api.github.com/repos/$owner/$repo/issues?state=$state&per_page=20",
                githubHeaders(token)
            )
            check(reply.status in 200..299) { githubError(reply) }
            val items = JsonParser.parseString(reply.body).asJsonArray
            val lines = items.filter { element ->
                val item = element.asJsonObject
                !item.has("pull_request")
            }.map { element ->
                val item = element.asJsonObject
                val number = item.get("number")?.asString ?: "?"
                val title = item.get("title")?.asString.orEmpty()
                val user = item.getAsJsonObject("user")?.get("login")?.asString.orEmpty()
                val comments = item.get("comments")?.asInt ?: 0
                "- #$number $title ($user, комментариев: $comments)"
            }
            if (lines.isEmpty()) "Issues не найдены." else lines.joinToString("\n")
        },
        McpTool(
            name = "github.create_issue",
            description = "Create an issue in a GitHub repository. Provide owner, repo, title and optional body.",
            inputSchema = schema(mapOf("owner" to "string", "repo" to "string", "title" to "string", "body" to "string"), listOf("owner", "repo", "title"))
        ) { args ->
            val token = githubToken(context)
            val owner = validOwner(args.required("owner"))
            val repo = validRepo(args.required("repo"))
            val title = args.required("title").trim().take(250)
            require(title.isNotEmpty()) { "Укажите заголовок issue" }
            requireConfirmation(confirmAction, "Создать issue «$title» в GitHub-репозитории $owner/$repo?")
            val payload = JsonObject().apply {
                addProperty("title", title)
                args.optional("body")?.let { addProperty("body", it.take(60_000)) }
            }
            val reply = httpRequest("POST", "https://api.github.com/repos/$owner/$repo/issues", githubHeaders(token), payload.toString())
            check(reply.status in 200..299) { githubError(reply) }
            val root = JsonParser.parseString(reply.body).asJsonObject
            "Issue создан: #${root.get("number")?.asString ?: "?"} ${root.get("html_url")?.asString.orEmpty()}"
        }
    )

    private fun githubToken(context: Context): String =
        IntegrationStore(context).readToken(GITHUB_PLUGIN)?.takeIf(String::isNotBlank)
            ?: error("Не задан токен GitHub. Откройте раздел «Плагины» и сохраните токен для интеграции GitHub.")

    private fun githubHeaders(token: String): Map<String, String> = mapOf(
        "Authorization" to "Bearer $token",
        "Accept" to "application/vnd.github+json",
        "X-GitHub-Api-Version" to "2022-11-28",
        "User-Agent" to "DroidPilot"
    )

    private fun validOwner(value: String): String {
        val text = value.trim()
        require(text.matches(Regex("[A-Za-z0-9_.-]{1,100}"))) { "Некорректное имя владельца репозитория" }
        return text
    }

    private fun validRepo(value: String): String {
        val text = value.trim()
        require(text.matches(Regex("[A-Za-z0-9_.-]{1,100}"))) { "Некорректное имя репозитория" }
        return text
    }

    private fun validRepoPath(value: String): String {
        val text = value.trim().trimStart('/')
        require(text.isNotEmpty() && text.length <= 400) { "Укажите путь к файлу в репозитории" }
        require(text.split('/').none { it == ".." || it == "." }) { "Путь не должен содержать .. или ." }
        return text
    }

    private fun encodePath(path: String): String =
        path.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }

    private fun githubError(reply: HttpReply): String {
        val message = runCatching {
            JsonParser.parseString(reply.body).asJsonObject.get("message")?.asString
        }.getOrNull()
        return "GitHub API: HTTP ${reply.status}" + (message?.let { " — $it" } ?: "")
    }

    // ---------- Gmail ----------

    private fun gmailTools(context: Context, confirmAction: ((String) -> Boolean)?): List<McpTool> = listOf(
        McpTool(
            name = "gmail.list",
            description = "Search Gmail messages. Provide optional query in Gmail search syntax (for example from:boss@example.com is:unread) and optional maxResults.",
            inputSchema = schema(mapOf("query" to "string", "maxResults" to "integer"), emptyList())
        ) { args ->
            val token = gmailToken(context)
            val query = args.optional("query").orEmpty().trim()
            val max = (args.optional("maxResults")?.toIntOrNull() ?: 10).coerceIn(1, 20)
            val listUrl = "https://gmail.googleapis.com/gmail/v1/users/me/messages?maxResults=$max" +
                (if (query.isBlank()) "" else "&q=" + URLEncoder.encode(query, "UTF-8"))
            val listReply = httpRequest("GET", listUrl, gmailHeaders(token))
            check(listReply.status in 200..299) { gmailError(listReply) }
            val listRoot = runCatching { JsonParser.parseString(listReply.body).asJsonObject }.getOrNull()
            val messages = listRoot?.getAsJsonArray("messages") ?: JsonArray()
            if (messages.size() == 0) "Письма не найдены." else messages.mapNotNull { element ->
                val id = element.asJsonObject.get("id")?.asString ?: return@mapNotNull null
                val detailUrl = "https://gmail.googleapis.com/gmail/v1/users/me/messages/$id" +
                    "?format=metadata&metadataHeaders=Subject&metadataHeaders=From&metadataHeaders=Date"
                val detail = httpRequest("GET", detailUrl, gmailHeaders(token))
                if (detail.status !in 200..299) return@mapNotNull "- id=$id (не удалось прочитать)"
                val root = runCatching { JsonParser.parseString(detail.body).asJsonObject }.getOrNull()
                    ?: return@mapNotNull "- id=$id"
                val headers = root.getAsJsonArray("payload")?.getAsJsonObject()?.getAsJsonArray("headers")
                fun header(name: String): String = headers?.firstOrNull {
                    it.asJsonObject.get("name")?.asString.equals(name, ignoreCase = true)
                }?.asJsonObject?.get("value")?.asString.orEmpty()
                val snippet = root.get("snippet")?.asString.orEmpty().replace(Regex("\\s+"), " ").take(160)
                "- [${header("Date")}] от ${header("From")} · тема: ${header("Subject").ifBlank { "(без темы)" }} · id=$id\n  $snippet"
            }.joinToString("\n")
        },
        McpTool(
            name = "gmail.send",
            description = "Send an email from the connected Gmail account. Provide to, subject, body and optional cc. The user must confirm sending.",
            inputSchema = schema(mapOf("to" to "string", "subject" to "string", "body" to "string", "cc" to "string"), listOf("to", "subject", "body"))
        ) { args ->
            val token = gmailToken(context)
            fun validAddress(value: String, label: String): String {
                val text = value.trim()
                require(text.matches(Regex("[^@\\s,;<>]+@[^@\\s,;<>]+\\.[^@\\s,;<>]+"))) { "Некорректный $label: $text" }
                return text
            }
            val to = args.required("to").split(',', ';').map { validAddress(it, "адрес получателя") }
            require(to.isNotEmpty() && to.size <= 10) { "Укажите от 1 до 10 получателей" }
            val cc = args.optional("cc")?.split(',', ';')?.map { it.trim() }?.filter { it.isNotEmpty() }?.map { validAddress(it, "адрес копии") }.orEmpty()
            val subject = args.required("subject").trim().take(300)
            val body = args.required("body")
            require(body.toByteArray(Charsets.UTF_8).size <= 512 * 1024) { "Письмо слишком большое" }
            requireConfirmation(
                confirmAction,
                "Отправить письмо на ${to.joinToString(", ")}" +
                    (cc.takeIf { it.isNotEmpty() }?.joinToString(", ", prefix = ", копия ") ?: "") +
                    " с темой «${subject.take(120)}»?"
            )
            val raw = buildString {
                append("To: ").append(to.joinToString(", ")).append("\r\n")
                if (cc.isNotEmpty()) append("Cc: ").append(cc.joinToString(", ")).append("\r\n")
                append("Subject: =?UTF-8?B?").append(Base64.getEncoder().encodeToString(subject.toByteArray(Charsets.UTF_8))).append("?=\r\n")
                append("MIME-Version: 1.0\r\n")
                append("Content-Type: text/plain; charset=UTF-8\r\n")
                append("Content-Transfer-Encoding: base64\r\n\r\n")
                append(Base64.getMimeEncoder(76, "\r\n".toByteArray()).encodeToString(body.toByteArray(Charsets.UTF_8)))
            }
            val payload = JsonObject().apply {
                addProperty("raw", Base64.getUrlEncoder().withoutPadding().encodeToString(raw.toByteArray(Charsets.UTF_8)))
            }
            val reply = httpRequest(
                "POST",
                "https://gmail.googleapis.com/gmail/v1/users/me/messages/send",
                gmailHeaders(token),
                payload.toString()
            )
            check(reply.status in 200..299) { gmailError(reply) }
            val id = runCatching { JsonParser.parseString(reply.body).asJsonObject.get("id")?.asString }.getOrNull()
            "Письмо отправлено: ${to.joinToString(", ")}" + (id?.let { " (id=$it)" } ?: "")
        }
    )

    private fun gmailToken(context: Context): String =
        IntegrationStore(context).readToken(GMAIL_PLUGIN)?.takeIf(String::isNotBlank)
            ?: error("Не задан токен Gmail. Откройте раздел «Плагины» и сохраните токен OAuth для интеграции Gmail.")

    private fun gmailHeaders(token: String): Map<String, String> = mapOf(
        "Authorization" to "Bearer $token",
        "Accept" to "application/json"
    )

    private fun gmailError(reply: HttpReply): String {
        val message = runCatching {
            JsonParser.parseString(reply.body).asJsonObject.getAsJsonObject("error")?.get("message")?.asString
        }.getOrNull()
        return "Gmail API: HTTP ${reply.status}" + (message?.let { " — $it" } ?: "")
    }

    // ---------- Shared helpers ----------

    private data class HttpReply(val status: Int, val body: String)

    private fun httpRequest(method: String, url: String, headers: Map<String, String>, body: String? = null): HttpReply {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 15_000
                readTimeout = 45_000
                instanceFollowRedirects = false
                headers.forEach { (name, value) -> setRequestProperty(name, value) }
                if (body != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
            }
            if (body != null) connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= 2 * 1024 * 1024) { "Ответ сервера слишком большой" }
                    output.write(buffer, 0, count)
                }
                output.toByteArray().toString(Charsets.UTF_8)
            }.orEmpty()
            HttpReply(status, text)
        } finally {
            connection?.disconnect()
        }
    }

    private fun requirePermission(context: Context, permission: String, what: String) {
        if (what.isEmpty()) return
        check(context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) {
            "Нет разрешения Android на доступ к $what. Откройте раздел «Плагины», найдите интеграцию и нажмите «Разрешения»."
        }
    }

    private fun schema(properties: Map<String, String>, required: List<String>): JsonObject = JsonObject().apply {
        addProperty("type", "object")
        add("properties", JsonObject().apply {
            properties.forEach { (name, type) -> add(name, JsonObject().apply { addProperty("type", type) }) }
        })
        add("required", JsonArray().apply { required.forEach { add(it) } })
    }

    private fun JsonObject.required(name: String): String =
        get(name)?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotBlank() }
            ?: error("$name is required")

    private fun JsonObject.optional(name: String): String? =
        get(name)?.takeIf { it.isJsonPrimitive }?.asString
}
