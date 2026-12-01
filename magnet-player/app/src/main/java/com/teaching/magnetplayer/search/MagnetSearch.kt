package com.teaching.magnetplayer.search

import com.teaching.magnetplayer.util.TorrentParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class MagnetSearchResult(
    val title: String,
    val infoHash: String,
    val sizeBytes: Long,
    val seeders: Int,
    val provider: String,
)

/** 搜索结果聚合：按 infoHash 去重、按做种数排序。 */
data class SearchOutcome(
    val results: List<MagnetSearchResult>,
    val failedProviders: List<String> = emptyList(),
)

interface MagnetSearchProvider {
    val id: String
    val displayName: String
    suspend fun search(query: String, limit: Int): List<MagnetSearchResult>
}

internal object SearchHttp {
    fun get(url: String, timeoutMs: Int = 12_000): String = runCatching {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = timeoutMs
        conn.readTimeout = timeoutMs
        conn.setRequestProperty("User-Agent", "MagnetPlayer/2.12 (+teaching)")
        conn.setRequestProperty("Accept", "*/*")
        conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
    }.getOrDefault("")
}

private fun String.urlEncoded(): String = URLEncoder.encode(this, "UTF-8")

internal fun parseSizeText(raw: String?): Long {
    if (raw.isNullOrBlank()) return 0L
    val text = raw.trim()
    val m = Regex("""(d+(?:.d+)?)s*(B|KB|KiB|MB|MiB|GB|GiB|TB|TiB)""", RegexOption.IGNORE_CASE).find(text) ?: return 0L
    val value = m.groupValues[1].toDoubleOrNull() ?: return 0L
    val unit = m.groupValues[2].uppercase()
    val factor = when (unit) {
        "B" -> 1L
        "KB", "KIB" -> 1024L
        "MB", "MIB" -> 1024L * 1024
        "GB", "GIB" -> 1024L * 1024 * 1024
        "TB", "TIB" -> 1024L * 1024 * 1024 * 1024
        else -> 1L
    }
    return (value * factor).toLong()
}

private fun stripCdata(s: String): String =
    s.replace("<![CDATA[", "").replace("]]>", "").trim()

/** The Pirate Bay 官方索引 API（apibay）：返回 JSON，含 info_hash / seeders / size。 */
class ApibayProvider : MagnetSearchProvider {
    override val id = "apibay"
    override val displayName = "The Pirate Bay"

    override suspend fun search(query: String, limit: Int): List<MagnetSearchResult> = withContext(Dispatchers.IO) {
        val body = SearchHttp.get("https://apibay.org/q.php?q=${query.urlEncoded()}&cat=0")
        if (body.isBlank() || !body.trimStart().startsWith("[")) return@withContext emptyList()
        runCatching {
            val arr = org.json.JSONArray(body)
            (0 until minOf(arr.length(), limit)).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val hash = o.optString("info_hash").uppercase()
                if (hash.length != 40 || hash == "0000000000000000000000000000000000000000") return@mapNotNull null
                val name = o.optString("name").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                MagnetSearchResult(
                    title = name,
                    infoHash = hash,
                    sizeBytes = o.optString("size").toLongOrNull() ?: 0L,
                    seeders = o.optString("seeders").toIntOrNull() ?: 0,
                    provider = displayName,
                )
            }
        }.getOrDefault(emptyList())
    }
}

/** Nyaa / Sukebei 的 RSS：包含 nyaa:infoHash，可直接构造磁力。 */
class NyaaProvider(
    private val site: String = "https://nyaa.si",
    override val displayName: String = "Nyaa",
) : MagnetSearchProvider {
    override val id = "nyaa"

    override suspend fun search(query: String, limit: Int): List<MagnetSearchResult> = withContext(Dispatchers.IO) {
        val url = "$site/?page=rss&q=${query.urlEncoded()}&c=0_0&f=0"
        val xml = SearchHttp.get(url)
        if (xml.isBlank()) return@withContext emptyList()
        val items = Regex("<item>(.*?)</item>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
            .findAll(xml)
            .take(limit)
            .toList()
        items.mapNotNull { match ->
            val item = match.groupValues[1]
            val hash = Regex("<nyaa:infoHash>([0-9a-fA-F]{40})</nyaa:infoHash>").find(item)
                ?.groupValues?.get(1)?.uppercase() ?: return@mapNotNull null
            val title = Regex("<title>(.*?)</title>", setOf(RegexOption.DOT_MATCHES_ALL))
                .find(item)?.groupValues?.get(1)?.let(::stripCdata) ?: return@mapNotNull null
            val size = Regex("<nyaa:size>(.*?)</nyaa:size>", setOf(RegexOption.DOT_MATCHES_ALL))
                .find(item)?.groupValues?.get(1)?.let(::stripCdata)
            val seeders = Regex("<nyaa:seeders>([0-9]+)</nyaa:seeders>").find(item)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            MagnetSearchResult(
                title = title,
                infoHash = hash,
                sizeBytes = parseSizeText(size),
                seeders = seeders,
                provider = displayName,
            )
        }
    }
}

class MagnetSearchRepository(private val providers: List<MagnetSearchProvider>) {

    suspend fun search(query: String, limitPerProvider: Int = 25): SearchOutcome = coroutineScope {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@coroutineScope SearchOutcome(emptyList())
        val outcomes = providers.map { provider ->
            async {
                runCatching { provider.search(trimmed, limitPerProvider) }
                    .fold(onSuccess = { provider.displayName to it }, onFailure = { provider.displayName to emptyList() })
            }
        }.awaitAll()

        val failed = mutableListOf<String>()
        val merged = LinkedHashMap<String, MagnetSearchResult>()
        outcomes.forEach { (name, list) ->
            if (list.isEmpty()) failed += name
            list.forEach { r ->
                val key = r.infoHash.uppercase()
                if (key.length != 40) return@forEach
                val exist = merged[key]
                if (exist == null || exist.seeders < r.seeders) merged[key] = r
            }
        }
        SearchOutcome(merged.values.sortedByDescending { it.seeders }, failed)
    }

    fun magnetOf(result: MagnetSearchResult): String {
        val name = result.title.replace("\n", " ")
        return "magnet:?xt=urn:btih:${result.infoHash}&dn=${name.urlEncoded()}"
    }

    companion object {
        fun default(): MagnetSearchRepository = MagnetSearchRepository(
            listOf(
                ApibayProvider(),
                NyaaProvider(),
                NyaaProvider("https://sukebei.nyaa.si", "Sukebei"),
            )
        )
    }
}
