package app.droidpilot

import org.jsoup.Jsoup
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.Instant
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

data class WebSearchResult(val title: String, val url: String, val snippet: String)

object WebSearchClient {
    private const val SEARCH_URL = "https://html.duckduckgo.com/html/"
    private const val MAX_RESULTS = 8
    private const val MAX_PAGE_CHARS = 18_000
    private const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024

    internal fun shouldSearchAutomatically(query: String): Boolean {
        val text = query.lowercase()
        val patterns = listOf(
            "сейчас", "сегодня", "вчера", "завтра", "актуаль", "последн", "новост",
            "цена", "стоимост", "курс", "погод", "расписан", "обновлен", "релиз",
            "версия", "найди", "поищи", "в интернете", "на данный момент", "сколько стоит",
            "где купить", "что происходит", "2026", "latest", "current", "news", "price",
            "weather", "release", "version", "today", "right now", "search the web"
        )
        return patterns.any { pattern ->
            if (pattern.contains(' ')) text.contains(pattern)
            else Regex("(?<![\\p{L}])" + Regex.escape(pattern) + "[\\p{L}]*").containsMatchIn(text)
        }
    }

    fun search(query: String): String {
        val normalized = query.trim()
        require(normalized.isNotEmpty()) { "Укажите поисковый запрос" }
        require(normalized.length <= 500) { "Поисковый запрос слишком длинный" }
        val url = SEARCH_URL + "?q=" + URLEncoder.encode(normalized, StandardCharsets.UTF_8.name())
        val connection = Jsoup.connect(url)
            .userAgent("Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36")
            .timeout(15_000)
            .maxBodySize(MAX_RESPONSE_BYTES)
            .followRedirects(false)
            .ignoreHttpErrors(false)
        val response = connection.execute()
        require(response.statusCode() in 200..299) { "Поисковик вернул HTTP ${response.statusCode()}" }
        val results = parseResults(response.body()).take(MAX_RESULTS)
        if (results.isEmpty()) return "По запросу «$normalized» поисковая выдача не вернула результатов. Не делай вывод, что информация проверена."
        return buildString {
            appendLine("Поиск выполнен: ${Instant.now()}")
            appendLine("Запрос: $normalized")
            appendLine("Найдено результатов: ${results.size}")
            results.forEachIndexed { index, item ->
                appendLine()
                appendLine("${index + 1}. ${item.title}")
                appendLine("URL: ${item.url}")
                if (item.snippet.isNotBlank()) appendLine("Фрагмент: ${item.snippet}")
            }
            appendLine()
            append("Фрагменты выдачи не заменяют проверку первоисточника. Открой важные страницы через web.open и укажи URL источников в ответе.")
        }
    }

    fun open(url: String): String {
        require(isSafePublicUrl(url)) { "Разрешены только публичные HTTPS-адреса сайтов" }
        val host = URI(url.trim()).host ?: error("Некорректный адрес сайта")
        val addresses = InetAddress.getAllByName(host)
        require(addresses.isNotEmpty() && addresses.all { isPublicAddress(it) }) {
            "Адрес сайта разрешается в локальную или служебную сеть; запрос заблокирован."
        }
        // Pin the connection to the already validated address so a second DNS answer
        // cannot redirect the request into the local network.
        val pinned = addresses.firstOrNull { isPublicAddress(it) } ?: error("Адрес сайта недоступен")
        val response = Jsoup.connect(url)
            .userAgent("Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36")
            .timeout(15_000)
            .maxBodySize(MAX_RESPONSE_BYTES)
            .followRedirects(false)
            .ignoreHttpErrors(true)
            .sslSocketFactory(PinnedHttpsSocketFactory(host, pinned, 15_000))
            .execute()
        require(response.statusCode() in 200..299) {
            if (response.statusCode() in 300..399) "Сайт перенаправляет запрос. Откройте конечную HTTPS-ссылку из результата поиска."
            else "Страница вернула HTTP ${response.statusCode()}"
        }
        val document = response.parse()
        document.select("script,style,noscript,svg,nav,footer,header,form,iframe").remove()
        val title = document.title().take(300)
        val text = document.body()?.text().orEmpty().take(MAX_PAGE_CHARS)
        require(text.isNotBlank()) { "На странице не найден читаемый текст" }
        return buildString {
            appendLine("Источник: ${response.url()}")
            appendLine("Заголовок: $title")
            appendLine("Получено: ${Instant.now()}")
            appendLine()
            append(text)
        }
    }

    internal fun parseResults(html: String): List<WebSearchResult> {
        val document = Jsoup.parse(html)
        return document.select(".result").mapNotNull { result ->
            val link = result.selectFirst("a.result__a") ?: return@mapNotNull null
            val target = resolveResultUrl(link.attr("href")) ?: return@mapNotNull null
            val title = link.text().trim().take(300)
            if (title.isBlank()) return@mapNotNull null
            val snippet = result.selectFirst(".result__snippet")?.text()?.trim()?.take(800).orEmpty()
            WebSearchResult(title, target, snippet)
        }.distinctBy { it.url }
    }

    private fun resolveResultUrl(raw: String): String? {
        val candidate = runCatching {
            val uri = URI(raw)
            if (uri.host?.endsWith("duckduckgo.com") == true) {
                val encoded = uri.rawQuery.orEmpty().split("&")
                    .firstOrNull { it.startsWith("uddg=") }?.substringAfter("uddg=")
                encoded?.let { URLDecoder.decode(it, StandardCharsets.UTF_8.name()) }
            } else raw
        }.getOrNull() ?: return null
        return candidate.takeIf { isSafePublicUrl(it) }
    }

    /** Creates TLS sockets only to the pinned public address, keeping SNI and hostname checks for [host]. */
    private class PinnedHttpsSocketFactory(
        private val host: String,
        private val address: InetAddress,
        private val timeoutMs: Int
    ) : SSLSocketFactory() {
        private val delegate = SSLContext.getDefault().socketFactory

        private fun configured(socket: SSLSocket, port: Int): SSLSocket {
            val params = socket.sslParameters
            params.endpointIdentificationAlgorithm = "HTTPS"
            runCatching { params.serverNames = listOf(SNIHostName(host)) }
            socket.sslParameters = params
            return socket
        }

        private fun connectPinned(port: Int): Socket {
            val raw = Socket()
            raw.connect(InetSocketAddress(address, port), timeoutMs)
            raw.soTimeout = timeoutMs
            return raw
        }

        override fun createSocket(s: Socket?, h: String?, p: Int, autoClose: Boolean): Socket {
            val port = if (p > 0) p else 443
            val raw = if (s != null && s.isConnected && s.inetAddress == address && s.port == port && port != 0) {
                s
            } else {
                runCatching { s?.close() }
                connectPinned(port)
            }
            return configured(delegate.createSocket(raw, host, port, true) as SSLSocket, port)
        }

        override fun createSocket(host: String?, port: Int): Socket =
            configured(delegate.createSocket(connectPinned(port), this.host, port, true) as SSLSocket, port)

        override fun createSocket(address: InetAddress?, port: Int): Socket =
            configured(delegate.createSocket(connectPinned(port), this.host, port, true) as SSLSocket, port)

        override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket =
            configured(delegate.createSocket(connectPinned(port), this.host, port, true) as SSLSocket, port)

        override fun createSocket(host: InetAddress?, port: Int, localHost: InetAddress?, localPort: Int): Socket =
            configured(delegate.createSocket(connectPinned(port), this.host, port, true) as SSLSocket, port)

        override fun getDefaultCipherSuites(): Array<String> = delegate.defaultCipherSuites

        override fun getSupportedCipherSuites(): Array<String> = delegate.supportedCipherSuites
    }

    internal fun isPublicAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
            address.isSiteLocalAddress || address.isMulticastAddress) return false
        val bytes = address.address.map { it.toInt() and 0xff }
        if (bytes.size == 16 && (bytes[0] and 0xfe) == 0xfc) return false
        if (bytes.size == 4) {
            val a = bytes[0]
            val b = bytes[1]
            if (a == 0 || a >= 224 || (a == 100 && b in 64..127) ||
                (a == 192 && b == 0) || (a == 198 && b in 18..19)) return false
        }
        return true
    }

    internal fun isSafePublicUrl(value: String): Boolean = runCatching {
        val uri = URI(value.trim())
        val host = uri.host?.lowercase() ?: return@runCatching false
        if (uri.scheme?.lowercase() != "https" || uri.userInfo != null || uri.port !in listOf(-1, 443)) return@runCatching false
        if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local") || host.endsWith(".internal")) return@runCatching false
        val bareHost = host.removePrefix("[").removeSuffix("]")
        if (bareHost.contains(':')) {
            // IPv6 literal: block unspecified, loopback, unique-local and link-local ranges.
            if (bareHost == "::" || bareHost == "::1" || bareHost.startsWith("fc") ||
                bareHost.startsWith("fd") || bareHost.startsWith("fe80:")) return@runCatching false
        } else {
            val octets = bareHost.split('.').map { it.toIntOrNull() }
            if (octets.size == 4 && octets.all { it != null && it in 0..255 }) {
                val a = octets[0]!!
                val b = octets[1]!!
                if (a == 0 || a == 10 || a == 127 || a >= 224 || (a == 100 && b in 64..127) ||
                    (a == 169 && b == 254) || (a == 172 && b in 16..31) ||
                    (a == 192 && b == 168) || (a == 198 && b in 18..19)) return@runCatching false
            }
        }
        true
    }.getOrDefault(false)
}
