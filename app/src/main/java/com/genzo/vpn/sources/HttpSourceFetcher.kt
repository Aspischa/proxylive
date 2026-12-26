package com.genzo.vpn.sources

import com.genzo.vpn.config.configJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

class SourceFetchException(message: String) : Exception(message)

data class FetchedSource(val text: String, val finalUrl: String)

class HttpSourceFetcher {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS)
        .build()

    fun fetch(source: SourceDescriptor): FetchedSource {
        val url = source.url
        val uri = runCatching { java.net.URI(url) }.getOrNull()
            ?: throw IllegalArgumentException("Источник должен использовать корректный HTTP(S) URL")
        require(uri.scheme in setOf("http", "https") && !uri.host.isNullOrBlank()) {
            "Источник должен использовать корректный HTTP(S) URL"
        }
        require(uri.userInfo == null) { "URL с встроенными учётными данными не поддерживается" }
        return if (isGithubRepository(url)) fetchGithubRepository(url) else fetchText(url)
    }

    private fun fetchText(url: String): FetchedSource {
        val response = client.newCall(request(url)).execute()
        response.use {
            if (!it.isSuccessful) throw SourceFetchException("HTTP ${it.code} при загрузке источника")
            val body = it.body ?: throw SourceFetchException("Пустой ответ источника")
            val bytes = body.bytes()
            if (bytes.size > MAX_BYTES) throw SourceFetchException("Источник превышает лимит 5 МБ")
            return FetchedSource(String(bytes, Charsets.UTF_8), it.request.url.toString())
        }
    }

    private fun fetchGithubRepository(url: String): FetchedSource {
        val normalized = url.trim().removeSuffix("/")
        val fileMatch = GITHUB_FILE.matchEntire(normalized)
        if (fileMatch != null) {
            val rawUrl = "https://raw.githubusercontent.com/${fileMatch.groupValues[1]}/${fileMatch.groupValues[2]}/" +
                "${fileMatch.groupValues[3]}/${fileMatch.groupValues[4]}"
            return fetchText(rawUrl)
        }
        val match = GITHUB_REPO.matchEntire(normalized)
            ?: throw SourceFetchException("Некорректный URL GitHub репозитория")
        val owner = match.groupValues[1]
        val repo = match.groupValues[2]
        val apiUrl = "https://api.github.com/repos/$owner/$repo/git/trees/HEAD?recursive=1"
        val response = client.newCall(request(apiUrl, github = true)).execute()
        val treeText = response.use {
            if (!it.isSuccessful) throw SourceFetchException("GitHub API: HTTP ${it.code}")
            it.body?.string() ?: throw SourceFetchException("Пустой ответ GitHub API")
        }
        val tree = configJson.parseToJsonElement(treeText).jsonObject["tree"] as? JsonArray
            ?: throw SourceFetchException("GitHub API не вернул дерево репозитория")
        val paths = tree.mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull null
            if (obj["type"]?.jsonPrimitive?.content != "blob") return@mapNotNull null
            val path = obj["path"]?.jsonPrimitive?.content ?: return@mapNotNull null
            val size = obj["size"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L
            path.takeIf { isTextPath(it) && size in 1..MAX_FILE_BYTES }
        }.distinct().take(20)
        if (paths.isEmpty()) throw SourceFetchException("В репозитории не найдено поддерживаемых текстовых файлов")
        val documents = paths.map { path ->
            val rawUrl = "https://raw.githubusercontent.com/$owner/$repo/HEAD/${path.split('/').joinToString("/") { it }}"
            fetchText(rawUrl).text
        }
        return FetchedSource(documents.joinToString("\n"), url)
    }

    private fun request(url: String, github: Boolean = false): Request = Request.Builder()
        .url(url)
        .header("User-Agent", "Genzo-Android/1.0")
        .header("Accept", if (github) "application/vnd.github+json" else "text/plain, application/json, application/octet-stream")
        .get()
        .build()

    private fun isTextPath(path: String): Boolean = path.substringAfterLast('.', "").lowercase() in setOf(
        "txt", "uri", "json", "conf", "config", "yaml", "yml", "list",
    )

    private fun isGithubRepository(url: String): Boolean {
        val normalized = url.trim().removeSuffix("/")
        return GITHUB_REPO.matches(normalized) || GITHUB_FILE.matches(normalized)
    }

    data class SourceDescriptor(val url: String)

    private companion object {
        const val MAX_BYTES = 5 * 1024 * 1024
        const val MAX_FILE_BYTES = 1024 * 1024
        val GITHUB_REPO = Regex("https://github\\.com/([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+)")
        val GITHUB_FILE = Regex("https://github\\.com/([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+)/(?:blob|raw)/([^/]+)/(.+)")
    }
}

fun sourceWarning(url: String, lastSuccessAt: Long?): String? {
    val warnings = mutableListOf<String>()
    if (url.startsWith("http://", ignoreCase = true)) warnings += "Незашифрованное HTTP-соединение"
    if (url.contains("github.com", ignoreCase = true)) warnings += "Публичный репозиторий: проверяйте содержимое"
    if (lastSuccessAt == null) warnings += "Успешного обновления ещё не было"
    return warnings.takeIf { it.isNotEmpty() }?.joinToString("; ")
}
