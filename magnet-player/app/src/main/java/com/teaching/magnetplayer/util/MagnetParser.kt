package com.teaching.magnetplayer.util

/**
 * 兼容层：历史调用点统一委托给 [TorrentParser]。
 * 真正的磁力解析 / 种子解析实现见 TorrentParser（纯 Kotlin，无第三方依赖）。
 */
object MagnetParser {

    fun isMagnet(text: String): Boolean = TorrentParser.isMagnet(text)

    fun isThunder(text: String): Boolean = TorrentParser.isThunder(text)

    fun isSupportedLink(text: String): Boolean = TorrentParser.isSupportedLink(text)

    fun extractLink(raw: String?): String? = TorrentParser.extractLink(raw)

    fun infoHash(text: String): String? = TorrentParser.infoHash(text)

    fun displayName(text: String): String? = TorrentParser.displayName(text)

    fun decodeThunderUrl(thunderUrl: String): String? = TorrentParser.decodeThunderUrl(thunderUrl)

    fun mediaCategory(fileName: String): MediaCategory = TorrentParser.mediaCategory(fileName)

    fun isPlayableMedia(fileName: String): Boolean = TorrentParser.isPlayableMedia(fileName)

    fun extensionOf(fileName: String): String = TorrentParser.extensionOf(fileName)
}
