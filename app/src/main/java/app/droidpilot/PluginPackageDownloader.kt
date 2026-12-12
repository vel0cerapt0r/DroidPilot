package app.droidpilot

import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

object PluginPackageUrlValidator {
    fun validate(value: String): Boolean = runCatching {
        val uri = URI(value.trim())
        uri.scheme.equals("https", ignoreCase = true) &&
            !uri.host.isNullOrBlank() &&
            uri.userInfo == null &&
            uri.fragment == null
    }.getOrDefault(false)
}

object PluginPackageDownloader {
    const val CONNECT_TIMEOUT_MS = 15_000
    const val READ_TIMEOUT_MS = 30_000

    fun download(urlValue: String): String {
        require(PluginPackageUrlValidator.validate(urlValue)) {
            "Разрешены только корректные HTTPS-ссылки без учётных данных"
        }
        val connection = URL(urlValue.trim()).openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.requestMethod = "GET"
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("User-Agent", "DroidPilot-Plugin-Importer")
            val status = connection.responseCode
            require(status in 200..299) {
                if (status in 300..399) "Ссылка перенаправляет на другой адрес; используйте прямую HTTPS-ссылку"
                else "Сервер вернул HTTP $status"
            }
            val declaredLength = connection.contentLengthLong
            require(declaredLength < 0 || declaredLength <= PluginPackageCodec.MAX_PACKAGE_CHARS) {
                "Пакет плагина слишком большой"
            }
            val bytes = connection.inputStream.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= PluginPackageCodec.MAX_PACKAGE_CHARS) {
                        "Пакет плагина слишком большой"
                    }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
            return bytes.toString(Charsets.UTF_8)
        } finally {
            connection.disconnect()
        }
    }
}
