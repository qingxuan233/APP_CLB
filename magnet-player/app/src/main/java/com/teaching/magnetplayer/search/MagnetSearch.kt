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
/** 由结果构造带 dn 的磁力链接（展示名便于解析后显示片名）。 */
fun magnetLinkOf(result: MagnetSearchResult): String {
    val name = result.title.replace("\n", " ")
    return "magnet:?xt=urn:btih:${result.infoHash}&dn=${SearchHttp.nameEncoded(name)}"
}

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
    fun nameEncoded(raw: String): String = URLEncoder.encode(raw, "UTF-8")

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

/** SolidTorrents：公开 JSON API，直接给 infohash / size / seeders，是最干净的一路。 */
class SolidTorrentsProvider : MagnetSearchProvider {
    override val id = "solidtorrents"
    override val displayName = "SolidTorrents"

    override suspend fun search(query: String, limit: Int): List<MagnetSearchResult> = withContext(Dispatchers.IO) {
        val body = SearchHttp.get("https://solidtorrents.net/api/v1/search?q=${query.urlEncoded()}&sort=seeders", 15_000)
        if (body.isBlank() || !body.trimStart().startsWith("{")) return@withContext emptyList()
        runCatching {
            val root = org.json.JSONObject(body)
            val arr = root.optJSONArray("results") ?: return@runCatching emptyList()
            (0 until minOf(arr.length(), limit)).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val hash = o.optString("infohash").uppercase()
                if (hash.length != 40) return@mapNotNull null
                val title = o.optString("title").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                MagnetSearchResult(
                    title = title,
                    infoHash = hash,
                    sizeBytes = o.optLong("size", 0L),
                    seeders = o.optInt("seeders", 0),
                    provider = displayName,
                )
            }
        }.getOrDefault(emptyList())
    }
}

/** BT4G：RSS 里 <link> 本身就是 magnet，字段最干净，无爬虫风险。 */
class Bt4gProvider : MagnetSearchProvider {
    override val id = "bt4g"
    override val displayName = "BT4G"

    override suspend fun search(query: String, limit: Int): List<MagnetSearchResult> = withContext(Dispatchers.IO) {
        val xml = SearchHttp.get("https://bt4gprx.com/search?q=${query.urlEncoded()}&page=rss", 15_000)
        if (xml.isBlank()) return@withContext emptyList()
        Regex("<item>(.*?)</item>", setOf(RegexOption.DOT_MATCHES_ALL))
            .findAll(xml)
            .mapNotNull { match ->
                val item = match.groupValues[1]
                val rawHash = Regex("urn:btih:([0-9a-zA-Z]{32,40})").find(item)?.groupValues?.get(1)
                    ?: return@mapNotNull null
                val hash = TorrentParser.normalizeInfoHash(rawHash) ?: return@mapNotNull null
                val title = Regex("<title>(.*?)</title>", setOf(RegexOption.DOT_MATCHES_ALL))
                    .find(item)?.groupValues?.get(1)?.let(::stripCdata) ?: return@mapNotNull null
                val size = Regex("<size>([0-9]+)</size>").find(item)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                MagnetSearchResult(title = title, infoHash = hash, sizeBytes = size, seeders = 0, provider = displayName)
            }
            .take(limit)
            .toList()
    }
}

/** Rutor：俄语区大站，搜索页直接带 magnet；HTML 解析按 magnet 锚点回溯标题。 */
class RutorProvider : MagnetSearchProvider {
    override val id = "rutor"
    override val displayName = "Rutor"

    override suspend fun search(query: String, limit: Int): List<MagnetSearchResult> = withContext(Dispatchers.IO) {
        val html = SearchHttp.get("https://rutor.info/search/0/0/000/0/${query.urlEncoded()}", 18_000)
        if (html.isBlank()) return@withContext emptyList()
        runCatching {
            val parts = html.split("magnet:?xt=urn:btih:")
            if (parts.size < 2) return@runCatching emptyList<MagnetSearchResult>()
            val out = ArrayList<MagnetSearchResult>()
            for (i in 1 until parts.size) {
                if (out.size >= limit) break
                val rawHash = parts[i].take(40).filter { it.isLetterOrDigit() }
                val hash = TorrentParser.normalizeInfoHash(rawHash) ?: continue
                val context = parts[i - 1].takeLast(700)
                val title = Regex(">([^<]{6,200})</a>")
                    .findAll(context)
                    .map { it.groupValues[1].trim() }
                    .lastOrNull { it.isNotBlank() && !it.contains("rutor", ignoreCase = true) } ?: continue
                out += MagnetSearchResult(title = title, infoHash = hash, sizeBytes = 0L, seeders = 0, provider = displayName)
            }
            out.toList()
        }.getOrDefault(emptyList())
    }
}

/**
 * BTDig：DHT 索引站，页面直接给出 magnet。属于"尽力而为"的源：
 * 站点有反爬/限速，解析失败时返回空列表，不阻塞其它源。
 */
class BtdigProvider : MagnetSearchProvider {
    override val id = "btdig"
    override val displayName = "BTDig"

    override suspend fun search(query: String, limit: Int): List<MagnetSearchResult> = withContext(Dispatchers.IO) {
        val html = SearchHttp.get("https://btdig.com/search?q=${query.urlEncoded()}&p=0", 18_000)
        if (html.isBlank()) return@withContext emptyList()
        runCatching { parse(html, limit) }.getOrDefault(emptyList())
    }

    private fun parse(html: String, limit: Int): List<MagnetSearchResult> {
        val parts = html.split("magnet:?xt=urn:btih:")
        if (parts.size < 2) return emptyList()
        val out = ArrayList<MagnetSearchResult>()
        for (i in 1 until parts.size) {
            if (out.size >= limit) break
            val rawHash = parts[i].take(40).filter { it.isLetterOrDigit() }
            val hash = TorrentParser.normalizeInfoHash(rawHash) ?: continue
            val context = parts[i - 1].takeLast(900)
            val title = Regex("<a[^>]*>([^<]{8,200})</a>", setOf(RegexOption.DOT_MATCHES_ALL))
                .findAll(context)
                .map { it.groupValues[1].trim() }
                .lastOrNull { it.isNotBlank() && !it.contains("BTDig") }
                ?: continue
            val size = Regex("([0-9]+(?:[.,][0-9]+)?)\\s*(TB|GB|MB|KB)", RegexOption.IGNORE_CASE)
                .find(context)?.let { m ->
                    val v = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return@let null
                    val unit = when (m.groupValues[2].uppercase()) {
                        "TB" -> 1L shl 40
                        "GB" -> 1L shl 30
                        "MB" -> 1L shl 20
                        else -> 1L shl 10
                    }
                    (v * unit).toLong()
                } ?: 0L
            out += MagnetSearchResult(title = title, infoHash = hash, sizeBytes = size, seeders = 0, provider = displayName)
        }
        return out
    }
}

/** TokyoTosho：RSS 全量源，条目描述里带 magnet；按关键词本地过滤。 */
class TokyoToshoProvider : MagnetSearchProvider {
    override val id = "tokyotosho"
    override val displayName = "TokyoTosho"

    override suspend fun search(query: String, limit: Int): List<MagnetSearchResult> = withContext(Dispatchers.IO) {
        val xml = SearchHttp.get("https://www.tokyotosho.info/rss.php?filter=1", 18_000)
        if (xml.isBlank()) return@withContext emptyList()
        val tokens = query.lowercase().split(' ', '-', '_').filter { it.length >= 3 }
        Regex("<item>(.*?)</item>", setOf(RegexOption.DOT_MATCHES_ALL))
            .findAll(xml)
            .mapNotNull { match ->
                val item = match.groupValues[1]
                val title = Regex("<title>(.*?)</title>", setOf(RegexOption.DOT_MATCHES_ALL))
                    .find(item)?.groupValues?.get(1)?.let(::stripCdata) ?: return@mapNotNull null
                if (tokens.isNotEmpty() && tokens.none { title.lowercase().contains(it) }) return@mapNotNull null
                val rawHash = Regex("magnet:\\?xt=urn:btih:([0-9a-zA-Z]{32,40})").find(item)
                    ?.groupValues?.get(1) ?: return@mapNotNull null
                val hash = TorrentParser.normalizeInfoHash(rawHash) ?: return@mapNotNull null
                MagnetSearchResult(title = title, infoHash = hash, sizeBytes = 0L, seeders = 0, provider = displayName)
            }
            .take(limit)
            .toList()
    }
}

/** 动漫花园：CN 可达，RSS 描述里直接带 magnet（常为 Base32 哈希）。 */
class DmhyProvider : MagnetSearchProvider {
    override val id = "dmhy"
    override val displayName = "动漫花园"

    override suspend fun search(query: String, limit: Int): List<MagnetSearchResult> = withContext(Dispatchers.IO) {
        val url = "https://dmhy.org/topics/rss/rss.xml?keyword=${query.urlEncoded()}"
        val xml = SearchHttp.get(url, 15_000)
        if (xml.isBlank()) return@withContext emptyList()
        Regex("<item>(.*?)</item>", setOf(RegexOption.DOT_MATCHES_ALL))
            .findAll(xml)
            .take(limit)
            .mapNotNull { match ->
                val item = match.groupValues[1]
                val rawHash = Regex("magnet:\\?xt=urn:btih:([0-9a-zA-Z]{32,40})").find(item)
                    ?.groupValues?.get(1) ?: return@mapNotNull null
                val hash = TorrentParser.normalizeInfoHash(rawHash) ?: return@mapNotNull null
                val title = Regex("<title>(.*?)</title>", setOf(RegexOption.DOT_MATCHES_ALL))
                    .find(item)?.groupValues?.get(1)?.let(::stripCdata) ?: return@mapNotNull null
                MagnetSearchResult(title = title, infoHash = hash, sizeBytes = 0L, seeders = 0, provider = displayName)
            }.toList()
    }
}

/** Mikan Project：Episode 链接路径本身就是 40 位 infoHash，可直接构造磁力。 */
class MikanProvider : MagnetSearchProvider {
    override val id = "mikan"
    override val displayName = "Mikan"

    override suspend fun search(query: String, limit: Int): List<MagnetSearchResult> = withContext(Dispatchers.IO) {
        val url = "https://mikanani.me/RSS/Search?searchstr=${query.urlEncoded()}"
        val xml = SearchHttp.get(url, 15_000)
        if (xml.isBlank()) return@withContext emptyList()
        Regex("<item>(.*?)</item>", setOf(RegexOption.DOT_MATCHES_ALL))
            .findAll(xml)
            .take(limit)
            .mapNotNull { match ->
                val item = match.groupValues[1]
                val hash = Regex("/Home/Episode/([0-9a-fA-F]{40})").find(item)
                    ?.groupValues?.get(1)?.uppercase() ?: return@mapNotNull null
                val title = Regex("<title>(.*?)</title>", setOf(RegexOption.DOT_MATCHES_ALL))
                    .find(item)?.groupValues?.get(1)?.let(::stripCdata) ?: return@mapNotNull null
                val size = Regex("<contentLength>([0-9]+)</contentLength>").find(item)
                    ?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                MagnetSearchResult(title = title, infoHash = hash, sizeBytes = size, seeders = 0, provider = displayName)
            }.toList()
    }
}

/**
 * Torznab 索引器（Jackett / Prowlarr 标准协议，开源界事实标准）：
 * 用户填一个聚合地址 + API Key，即可一次接入几十个索引源（含中文站），
 * 这是"功能强大"的关键扩展点，比逐个爬站稳定得多。
 */
class TorznabProvider(private val baseUrl: String, private val apiKey: String) : MagnetSearchProvider {
    override val id = "torznab"
    override val displayName = "自定义索引器"

    override suspend fun search(query: String, limit: Int): List<MagnetSearchResult> = withContext(Dispatchers.IO) {
        if (baseUrl.isBlank()) return@withContext emptyList()
        val sep = if (baseUrl.contains('?')) "&" else "?"
        val url = baseUrl + sep + "apikey=${apiKey.urlEncoded()}&t=search&q=${query.urlEncoded()}&limit=${limit}"
        val xml = SearchHttp.get(url, 20_000)
        if (xml.isBlank()) return@withContext emptyList()
        Regex("<item>(.*?)</item>", setOf(RegexOption.DOT_MATCHES_ALL))
            .findAll(xml)
            .take(limit)
            .mapNotNull { match ->
                val item = match.groupValues[1]
                val magnet = Regex("magnet:\\?xt=urn:btih:([0-9a-zA-Z]{32,40})").find(item)?.groupValues?.get(1)
                val attrHash = Regex("name=\"infohash\" value=\"([0-9a-fA-F]{40})\"").find(item)?.groupValues?.get(1)
                val hash = TorrentParser.normalizeInfoHash(attrHash ?: magnet ?: "") ?: return@mapNotNull null
                val title = Regex("<title>(.*?)</title>", setOf(RegexOption.DOT_MATCHES_ALL))
                    .find(item)?.groupValues?.get(1)?.let(::stripCdata) ?: return@mapNotNull null
                val size = Regex("<size>([0-9]+)</size>").find(item)?.groupValues?.get(1)?.toLongOrNull()
                    ?: Regex("<torznab:attr name=\"size\" value=\"([0-9]+)\"").find(item)?.groupValues?.get(1)?.toLongOrNull()
                    ?: 0L
                val seeders = Regex("<torznab:attr name=\"seeders\" value=\"([0-9]+)\"").find(item)
                    ?.groupValues?.get(1)?.toIntOrNull() ?: 0
                MagnetSearchResult(title = title, infoHash = hash, sizeBytes = size, seeders = seeders, provider = displayName)
            }.toList()
    }
}

class MagnetSearchRepository(private val providers: List<MagnetSearchProvider>) {

    /**
     * 聚合搜索。
     *
     * 召回优化：编号类关键词（如 IPZZ-958 / SSIS-001）在不同站点写法不同，
     * 这里额外跑「去连字符」与「大写」变体，命中率明显高于单次查询；
     * 变体最多 2 个，避免请求量翻倍过多。
     */
    suspend fun search(query: String, limitPerProvider: Int = 30): SearchOutcome = coroutineScope {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@coroutineScope SearchOutcome(emptyList())
        val variants = queryVariants(trimmed)
        val outcomes = providers.flatMap { provider ->
            variants.map { variant ->
                async {
                    val hits: List<MagnetSearchResult> = runCatching {
                        provider.search(variant, limitPerProvider)
                    }.getOrDefault(emptyList())
                    provider.displayName to hits
                }
            }
        }.awaitAll()

        val merged = LinkedHashMap<String, MagnetSearchResult>()
        val providerHits = HashMap<String, Int>()
        outcomes.forEach { (name, list) ->
            providerHits[name] = (providerHits[name] ?: 0) + list.size
            list.forEach { r ->
                val key = r.infoHash.uppercase()
                if (key.length != 40) return@forEach
                val exist = merged[key]
                if (exist == null || exist.seeders < r.seeders) merged[key] = r
            }
        }
        val failed = providers.map { it.displayName }.filter { (providerHits[it] ?: 0) == 0 }
        SearchOutcome(
            merged.values.sortedWith(compareByDescending<MagnetSearchResult> { it.seeders }.thenByDescending { it.sizeBytes }),
            failed,
        )
    }

    /** 编号类查询的写法变体（最多 2 个，含原查询）。 */
    private fun queryVariants(query: String): List<String> {
        val out = LinkedHashSet<String>()
        out += query
        val looksLikeCode = query.any { it.isDigit() } && query.length <= 26 && !query.contains(' ')
        if (looksLikeCode) {
            if (query.contains('-')) {
                out += query.replace("-", "")
            } else if (query.none { it.isLetter() && it.isLowerCase() }) {
                out += query.uppercase()
            }
        }
        return out.map { it }.distinctBy { it.lowercase() }.take(2)
    }

    fun magnetOf(result: MagnetSearchResult): String {
        val name = result.title.replace("\n", " ")
        return "magnet:?xt=urn:btih:${result.infoHash}&dn=${name.urlEncoded()}"
    }

    companion object {
        fun default(): MagnetSearchRepository = fromConfig("", "")

        /** 按设置构建：内置源 + （可选）Torznab 自定义索引器。 */
        fun fromConfig(torznabUrl: String, torznabKey: String): MagnetSearchRepository {
            val providers = mutableListOf<MagnetSearchProvider>()
            providers += NyaaProvider("https://sukebei.nyaa.si", "Sukebei")
            providers += DmhyProvider()
            providers += SolidTorrentsProvider()
            providers += Bt4gProvider()
            providers += RutorProvider()
            providers += BtdigProvider()
            providers += TokyoToshoProvider()
            providers += MikanProvider()
            providers += NyaaProvider()
            providers += ApibayProvider()
            if (torznabUrl.isNotBlank()) providers += TorznabProvider(torznabUrl, torznabKey)
            return MagnetSearchRepository(providers)
        }
    }
}
