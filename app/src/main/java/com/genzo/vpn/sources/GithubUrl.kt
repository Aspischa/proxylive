package com.genzo.vpn.sources

import java.net.URI
import java.net.URLEncoder

/** A public GitHub repository or one file in that repository. */
data class GithubTarget(
    val owner: String,
    val repository: String,
    val ref: String? = null,
    val path: String? = null,
) {
    val isRepository: Boolean get() = path == null

    val url: String
        get() = if (isRepository) {
            "https://github.com/$owner/$repository"
        } else {
            "https://github.com/$owner/$repository/blob/$ref/$path"
        }

    val displayName: String
        get() = "GitHub: $owner/$repository" + if (path == null) "" else "/$path"

    fun apiUrl(): String =
        "https://api.github.com/repos/$owner/$repository/git/trees/HEAD?recursive=1"

    fun rawUrl(path: String = this.path.orEmpty(), ref: String = this.ref ?: "HEAD"): String =
        "https://raw.githubusercontent.com/$owner/$repository/${GithubUrl.encodeSegment(ref)}/" +
            path.split('/').joinToString("/") { GithubUrl.encodeSegment(it) }
}

object GithubUrl {
    private val namePart = Regex("^[A-Za-z0-9_.-]+$")

    fun parse(input: String): GithubTarget {
        val value = input.trim()
        require(value.isNotEmpty()) { "Укажите ссылку на GitHub" }
        val uri = runCatching { URI(value) }.getOrNull()
            ?: throw IllegalArgumentException("Некорректная ссылка GitHub")
        require(uri.scheme == "https" && !uri.host.isNullOrBlank()) {
            "Используйте публичную HTTPS-ссылку GitHub"
        }
        require(uri.userInfo == null && uri.rawQuery == null && uri.rawFragment == null) {
            "Ссылка GitHub не должна содержать учётные данные, query или fragment"
        }
        val segments = uri.path.orEmpty().split('/').filter { it.isNotEmpty() }
        val host = uri.host.lowercase()
        return when (host) {
            "github.com" -> parseGithubCom(segments)
            "raw.githubusercontent.com" -> parseRaw(segments)
            else -> throw IllegalArgumentException("Ожидается github.com или raw.githubusercontent.com")
        }
    }

    fun isGithubUrl(input: String): Boolean = runCatching { parse(input) }.isSuccess

    private fun parseGithubCom(segments: List<String>): GithubTarget {
        require(segments.size >= 2) { "Укажите владельца и репозиторий GitHub" }
        val owner = validName(segments[0], "владельца")
        val repository = validName(segments[1].removeSuffix(".git"), "репозитория")
        if (segments.size == 2) return GithubTarget(owner, repository)
        require(segments.size >= 5 && segments[2] in setOf("blob", "raw")) {
            "Укажите репозиторий или ссылку на файл GitHub"
        }
        val (ref, pathParts) = refAndPath(segments, refIndex = 3)
        val path = pathParts.joinToString("/") { validPathPart(it, "пути файла") }
        return GithubTarget(owner, repository, ref, path)
    }

    private fun parseRaw(segments: List<String>): GithubTarget {
        require(segments.size >= 4) { "В RAW-ссылке не указан файл" }
        val owner = validName(segments[0], "владельца")
        val repository = validName(segments[1].removeSuffix(".git"), "репозитория")
        val (ref, pathParts) = refAndPath(segments, refIndex = 2)
        val path = pathParts.joinToString("/") { validPathPart(it, "пути файла") }
        return GithubTarget(owner, repository, ref, path)
    }

    private fun refAndPath(segments: List<String>, refIndex: Int): Pair<String, List<String>> {
        val isFullRef = segments.size > refIndex + 2 &&
            segments[refIndex] == "refs" && segments[refIndex + 1] in setOf("heads", "tags")
        val ref = validPathPart(segments[if (isFullRef) refIndex + 2 else refIndex], "ветки")
        val pathStart = if (isFullRef) refIndex + 3 else refIndex + 1
        require(pathStart < segments.size) { "В ссылке GitHub не указан файл" }
        return ref to segments.drop(pathStart)
    }

    private fun validName(value: String, label: String): String {
        require(value.isNotBlank() && namePart.matches(value)) { "Некорректное имя $label GitHub" }
        require(value != "." && value != "..") { "Некорректное имя $label GitHub" }
        return value
    }

    private fun validPathPart(value: String, label: String): String {
        require(value.isNotBlank() && value != "." && value != ".." && !value.contains('\\')) {
            "Некорректный $label GitHub"
        }
        return value
    }

    fun encodeSegment(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}
