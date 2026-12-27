package com.genzo.vpn.sources

import com.genzo.vpn.config.configJson
import com.genzo.vpn.config.decodeBase64
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

class SourceFetchException(message: String) : Exception(message)

data class FetchedSource(val text: String, val finalUrl: String)
data class FetchedDocument(val path: String, val text: String)

class HttpSourceFetcher {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS)
        .build()

    fun fetch(source: SourceDescriptor): FetchedSource {
        val documents = fetchDocuments(source)
        return FetchedSource(
            text = documents.joinToString("\n") { it.text },
            finalUrl = source.url,
        )
    }

    /**
     * Downloads independent documents so a repository containing JSON and URI
     * subscriptions does not have to be concatenated into one invalid file.
     */
    fun fetchDocuments(source: SourceDescriptor): List<FetchedDocument> {
        val github = if (isGithubHost(source.url)) GithubUrl.parse(source.url) else null
        return if (github != null) fetchGithubDocuments(github) else {
            listOf(FetchedDocument(source.url, fetchText(source.url).text))
        }
    }

    private fun fetchGithubDocuments(target: GithubTarget): List<FetchedDocument> {
        target.path?.let { path ->
            return listOf(FetchedDocument(path, fetchGithubDocument(target, path)))
        }

        val response = client.newCall(request(target.apiUrl(), github = true)).execute()
        val treeText = response.use {
            if (!it.isSuccessful) throw SourceFetchException("GitHub API: HTTP ${it.code}")
            it.body?.string() ?: throw SourceFetchException("Пустой ответ GitHub API")
        }
        val root = runCatching { configJson.parseToJsonElement(treeText).jsonObject }
            .getOrElse { throw SourceFetchException("GitHub API вернул некорректный JSON") }
        if (root["truncated"]?.toString() == "true") {
            throw SourceFetchException("Дерево репозитория усечено GitHub; укажите конкретный файл")
        }
        val tree = root["tree"] as? JsonArray
            ?: throw SourceFetchException("GitHub API не вернул дерево репозитория")
        val paths = tree.mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull null
            if ((obj["type"] as? JsonPrimitive)?.content != "blob") return@mapNotNull null
            val path = (obj["path"] as? JsonPrimitive)?.content ?: return@mapNotNull null
            val size = (obj["size"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L
            path.takeIf { isTextPath(it) && size in 1..MAX_FILE_BYTES }
        }.distinct()
        val selectedPaths = selectRepositoryPaths(paths)
        if (selectedPaths.isEmpty()) {
            throw SourceFetchException(
                "В репозитории не найдено поддерживаемых конфигураций; укажите конкретный файл",
            )
        }
        return selectedPaths.map { path ->
            FetchedDocument(path, fetchGithubDocument(target, path))
        }
    }

    private fun fetchGithubDocument(target: GithubTarget, path: String): String {
        try {
            return fetchText(target.rawUrl(path)).text
        } catch (rawError: Exception) {
            try {
                return fetchGithubApiText(target, path)
            } catch (apiError: Exception) {
                throw SourceFetchException(
                    "GitHub: не удалось загрузить файл $path через RAW и API. " +
                        "RAW: ${rawError.message ?: rawError.javaClass.simpleName}; " +
                        "API: ${apiError.message ?: apiError.javaClass.simpleName}",
                )
            }
        }
    }

    private fun fetchGithubApiText(target: GithubTarget, path: String): String {
        val encodedPath = path.split('/').joinToString("/") { GithubUrl.encodeSegment(it) }
        val ref = GithubUrl.encodeSegment(target.ref ?: "HEAD")
        val url = "https://api.github.com/repos/${target.owner}/${target.repository}" +
            "/contents/$encodedPath?ref=$ref"
        val response = client.newCall(request(url, github = true)).execute()
        response.use {
            if (!it.isSuccessful) throw SourceFetchException("GitHub API: HTTP ${it.code}")
            val body = it.body?.string() ?: throw SourceFetchException("Пустой ответ GitHub API")
            val root = runCatching { configJson.parseToJsonElement(body).jsonObject }
                .getOrElse { throw SourceFetchException("GitHub API вернул некорректный JSON") }
            val encoding = (root["encoding"] as? JsonPrimitive)?.content
            val content = (root["content"] as? JsonPrimitive)?.content
            if (encoding != "base64" || content.isNullOrBlank()) {
                throw SourceFetchException("GitHub API не вернул содержимое файла")
            }
            return decodeBase64(content)
        }
    }

    /**
     * Large public repositories often contain dozens of exports and routing
     * lists. Prefer root proxy lists, then likely proxy files, rather than
     * failing or downloading unrelated formats indiscriminately.
     */
    internal fun selectRepositoryPaths(paths: List<String>): List<String> {
        val candidates = paths.filterNot(::isRoutingListPath)
        if (candidates.size <= MAX_REPO_FILES) return candidates

        val rootProxy = candidates.filter { !it.contains('/') && isProxyConfigName(it) }
        val nestedProxy = candidates.filter { it.contains('/') && isProxyConfigName(it) }
        val rootAny = candidates.filter { !it.contains('/') }
        val selected = when {
            rootProxy.isNotEmpty() -> rootProxy
            nestedProxy.isNotEmpty() -> nestedProxy
            rootAny.isNotEmpty() -> rootAny
            else -> candidates
        }
        return selected.distinct().take(MAX_REPO_FILES)
    }

    internal fun isRoutingListPath(path: String): Boolean {
        val value = path.lowercase()
        val routingMarkers = listOf(
            "cidr", "sni", "routing", "route", "whitelist", "white-list",
            "white_list", "blacklist", "black-list", "black_list", "domains",
            "ip-list", "ip_list", "filter",
        )
        return routingMarkers.any { value.contains(it) }
    }

    private fun isProxyConfigName(path: String): Boolean {
        val name = path.substringAfterLast('/').lowercase()
        val markers = listOf(
            "vless", "vmess", "shadow", "trojan", "hysteria", "hy2",
            "tuic", "socks", "proxy", "config", "subscription",
        )
        if (markers.any { name.contains(it) }) return true
        return name.contains("ss") && (
            name.startsWith("ss") || name.contains("_ss") ||
                name.contains("-ss") || name.contains("+ss")
            )
    }

    private fun fetchText(url: String): FetchedSource {
        val uri = runCatching { java.net.URI(url) }.getOrNull()
            ?: throw IllegalArgumentException("Источник должен использовать корректный HTTP(S) URL")
        require(uri.scheme in setOf("http", "https") && !uri.host.isNullOrBlank()) {
            "Источник должен использовать корректный HTTP(S) URL"
        }
        require(uri.userInfo == null) { "URL с встроенными учётными данными не поддерживается" }
        val response = client.newCall(request(url)).execute()
        response.use {
            if (!it.isSuccessful) throw SourceFetchException("HTTP ${it.code} при загрузке источника")
            val body = it.body ?: throw SourceFetchException("Пустой ответ источника")
            if (body.contentLength() > MAX_BYTES) {
                throw SourceFetchException("Источник превышает лимит 5 МБ")
            }
            val bytes = body.bytes()
            if (bytes.size > MAX_BYTES) throw SourceFetchException("Источник превышает лимит 5 МБ")
            return FetchedSource(String(bytes, Charsets.UTF_8), it.request.url.toString())
        }
    }

    private fun request(url: String, github: Boolean = false): Request = Request.Builder()
        .url(url)
        .header("User-Agent", "Genzo-Android/1.0")
        .header("Accept", if (github) "application/vnd.github+json" else "text/plain, application/json, application/octet-stream")
        .header("X-GitHub-Api-Version", "2022-11-28")
        .get()
        .build()

    private fun isTextPath(path: String): Boolean = path.substringAfterLast('.', "").lowercase() in setOf(
        "txt", "uri", "json", "conf", "config", "list",
    )

    private fun isGithubHost(url: String): Boolean {
        val host = runCatching { java.net.URI(url).host?.lowercase() }.getOrNull()
        return host == "github.com" || host == "raw.githubusercontent.com"
    }

    data class SourceDescriptor(val url: String)

    private companion object {
        const val MAX_BYTES = 5 * 1024 * 1024
        const val MAX_FILE_BYTES = 1024 * 1024
        const val MAX_REPO_FILES = 50
    }
}

fun sourceWarning(url: String, lastSuccessAt: Long?): String? {
    val warnings = mutableListOf<String>()
    if (url.startsWith("http://", ignoreCase = true)) warnings += "Незашифрованное HTTP-соединение"
    if (url.contains("github.com", ignoreCase = true) || url.contains("raw.githubusercontent.com", ignoreCase = true)) {
        warnings += "Публичный репозиторий: проверяйте содержимое"
    }
    if (lastSuccessAt == null) warnings += "Успешного обновления ещё не было"
    return warnings.takeIf { it.isNotEmpty() }?.joinToString("; ")
}
