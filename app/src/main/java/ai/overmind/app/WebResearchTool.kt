package ai.overmind.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.net.URLDecoder

data class WebSearchItem(
    val title: String,
    val url: String,
    val snippet: String
)

object WebResearchTool {
    suspend fun search(query: String): String = withContext(Dispatchers.IO) {
        val cleanQuery = query.trim().take(160)
        require(cleanQuery.length >= 2) { "Từ khóa tìm kiếm cần ít nhất 2 ký tự." }
        val endpoint = "https://html.duckduckgo.com/html/?q=" + URLEncoder.encode(cleanQuery, "UTF-8")
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 12000
            readTimeout = 15000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36")
            setRequestProperty("Accept", "text/html")
        }
        try {
            val code = connection.responseCode
            require(code in 200..299) { "Công cụ tìm kiếm trả về HTTP $code." }
            val html = connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                buildString {
                    val buffer = CharArray(8192)
                    var total = 0
                    while (total < 1_200_000) {
                        val count = reader.read(buffer, 0, minOf(buffer.size, 1_200_000 - total))
                        if (count < 0) break
                        append(buffer, 0, count)
                        total += count
                    }
                }
            }
            val anchorPattern = Regex("""(?is)<a\b(?=[^>]*class=["'][^"']*result__a)(?=[^>]*href=["']([^"']+)["'])[^>]*>(.*?)</a>""")
            val matches = anchorPattern.findAll(html).take(6).toList()
            val results = matches.mapIndexedNotNull { index, match ->
                val title = cleanHtml(match.groupValues[2])
                val rawHref = match.groupValues[1]
                val resultUrl = normalizeResultUrl(rawHref)
                val nextAnchor = matches.getOrNull(index + 1)?.range?.first ?: html.length
                val blockStart = match.range.last + 1
                val section = html.substring(blockStart, nextAnchor)
                val snippetMatch = Regex("""(?is)<(?:a|div)[^>]*class=["'][^"']*result__snippet[^"']*["'][^>]*>(.*?)</(?:a|div)>""")
                    .find(section)
                val snippet = snippetMatch?.groupValues?.getOrNull(1)?.let(::cleanHtml).orEmpty()
                if (title.isBlank() || !resultUrl.startsWith("https://")) null
                else WebSearchItem(title.take(180), resultUrl, snippet.take(400))
            }.distinctBy { it.url }.take(5)

            if (results.isEmpty()) {
                "DuckDuckGo không trả về kết quả có thể đọc được. Có thể trang yêu cầu xác minh hoặc thay đổi cấu trúc."
            } else {
                buildString {
                    appendLine("TÌM KIẾM WEB: $cleanQuery")
                    appendLine("Nguồn: DuckDuckGo HTML. Kết quả cần được mở và kiểm tra trước khi xem là đã xác minh.")
                    results.forEachIndexed { index, item ->
                        appendLine()
                        appendLine("${index + 1}. ${item.title}")
                        if (item.snippet.isNotBlank()) appendLine(item.snippet)
                        appendLine("URL: ${item.url}")
                    }
                }.take(7000)
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun normalizeResultUrl(raw: String): String {
        val decoded = cleanHtml(raw)
        if (decoded.startsWith("//")) return "https:$decoded"
        if (decoded.startsWith("https://")) {
            val redirect = runCatching {
                val uri = java.net.URI(decoded)
                val target = uri.rawQuery?.split('&')
                    ?.firstOrNull { it.startsWith("uddg=") }
                    ?.substringAfter("uddg=")
                target?.let { URLDecoder.decode(it, "UTF-8") }
            }.getOrNull()
            return redirect?.takeIf { it.startsWith("https://") } ?: decoded
        }
        return ""
    }

    private fun cleanHtml(value: String): String {
        return value
            .replace(Regex("""(?is)<script.*?</script>|<style.*?</style>"""), " ")
            .replace(Regex("""(?s)<[^>]+>"""), " ")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
            .replace(Regex("""&#(\d+);""")) { match ->
                match.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: " "
            }
            .replace(Regex("""\s+"""), " ")
            .trim()
    }
}
