package com.teaching.magnetplayer.p2p

/**
 * 公共 Tracker 兜底列表（参考 qBittorrent / aria2 的默认 tracker 做法）：
 * 只有 xt=urn:btih、没有 tr= 的磁力链接，如果不补 tracker，就只能靠 DHT 找人，
 * 在受限网络下几乎必然失败。这里给出一批长期在线的公共 tracker 作为补充。
 */
object PublicTrackers {

    private val UDP_TRACKERS = listOf(
        "udp://tracker.opentrackr.org:1337/announce",
        "udp://open.stealth.si:80/announce",
        "udp://tracker.torrent.eu.org:451/announce",
        "udp://explodie.org:6969/announce",
        "udp://tracker.moeking.me:6969/announce",
        "udp://tracker.dler.org:6969/announce",
        "udp://tracker1.myporn.club:9337/announce",
        "udp://opentracker.i2p.rocks:6969/announce",
    )

    private val HTTP_TRACKERS = listOf(
        "https://tracker.tamersunion.org:443/announce",
        "https://tracker.nanoha.org/announce",
        "udp://tracker.openbittorrent.com:6969/announce",
        "udp://tracker.bitsearch.to:1337/announce",
        "https://tracker.7rozen.com/announce",
        "udp://t1.leeching.tools:443/announce",
        "udp://tracker.zerobytes.xyz:1337/announce",
        "https://tracker.highdefsource.org/announce",
    )

    val all: List<String> get() = UDP_TRACKERS + HTTP_TRACKERS

    /** 磁力链接自身带的 tracker 优先，再补公共列表。 */
    fun merge(own: List<String>): List<String> = (own + all).filter { it.isNotBlank() }.distinct()
}
