package com.teaching.magnetplayer.p2p

import com.teaching.magnetplayer.util.TorrentParser
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.security.MessageDigest
import kotlin.random.Random

data class PeerAddr(val host: String, val port: Int) {
    override fun toString(): String = "$host:$port"
}

internal const val MAX_METADATA_PIECE = 16 * 1024

internal val LOCAL_PEER_ID: ByteArray = ("-MP0220-" + Random.nextBytes(12).joinToString("") { String.format("%02X", it) })
    .toByteArray(Charsets.US_ASCII)

private val HEX = charArrayOf('0', '1', '2', '3', '4', '5', '6', '7', '8', '9', 'A', 'B', 'C', 'D', 'E', 'F')

internal fun percentEncode(bytes: ByteArray): String {
    val sb = StringBuilder(bytes.size * 3)
    for (b in bytes) {
        val v = b.toInt() and 0xFF
        val isSafe = (v in 0x30..0x39) || (v in 0x41..0x5A) || (v in 0x61..0x7A)
        if (isSafe) sb.append(v.toChar()) else {
            sb.append('%')
            sb.append(HEX[v shr 4])
            sb.append(HEX[v and 0x0F])
        }
    }
    return sb.toString()
}

internal fun sha1(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-1").digest(bytes)

internal fun parseCompactPeers(raw: ByteArray): List<PeerAddr> {
    val list = mutableListOf<PeerAddr>()
    var i = 0
    while (i + 5 < raw.size) {
        val ip = "${raw[i].toInt() and 0xFF}.${raw[i + 1].toInt() and 0xFF}.${raw[i + 2].toInt() and 0xFF}.${raw[i + 3].toInt() and 0xFF}"
        val port = ((raw[i + 4].toInt() and 0xFF) shl 8) or (raw[i + 5].toInt() and 0xFF)
        if (port in 1..65535 && !ip.startsWith("0.0.0.0")) list += PeerAddr(ip, port)
        i += 6
    }
    return list
}

/** 解析 tracker 响应中的 peers 字段（compact 字节串或字典列表）。 */
internal fun extractPeers(decoded: Any?): List<PeerAddr> {
    val map = decoded as? Map<*, *> ?: return emptyList()
    val peers = map["peers"] ?: return emptyList()
    return when (peers) {
        is ByteArray -> parseCompactPeers(peers)
        is List<*> -> peers.mapNotNull { item ->
            val m = item as? Map<*, *> ?: return@mapNotNull null
            val ip = (m["ip"] as? ByteArray)?.let { String(it, Charsets.US_ASCII) } ?: return@mapNotNull null
            val port = (m["port"] as? Number)?.toInt() ?: return@mapNotNull null
            if (port in 1..65535) PeerAddr(ip, port) else null
        }
        else -> emptyList()
    }
}

// ============================ HTTP / HTTPS Tracker ============================

object HttpTracker {

    fun announce(trackers: List<String>, infoHash: ByteArray, port: Int, left: Long): List<PeerAddr> {
        val peers = mutableListOf<PeerAddr>()
        for (tracker in trackers) {
            if (!tracker.startsWith("http", ignoreCase = true)) continue
            runCatching {
                val sep = if (tracker.contains('?')) "&" else "?"
                val url = tracker + sep +
                    "info_hash=" + percentEncode(infoHash) +
                    "&peer_id=" + percentEncode(LOCAL_PEER_ID) +
                    "&port=" + port +
                    "&uploaded=0&downloaded=0&left=" + left +
                    "&compact=1&event=started&numwant=200"
                val conn = URL(url).openConnection()
                conn.connectTimeout = 8000
                conn.readTimeout = 10000
                if (conn is HttpURLConnection) {
                    conn.setRequestProperty("User-Agent", "MagnetPlayer/2.2")
                }
                val body = conn.getInputStream().use { it.readBytes() }
                peers += extractPeers(TorrentParser.Bencode.decode(body))
            }
        }
        return peers.distinct()
    }
}

// ============================ UDP Tracker (BEP-15) ============================

object UdpTracker {

    private const val MAGIC = 0x41727101980L

    fun announce(host: String, port: Int, infoHash: ByteArray, peerPort: Int, left: Long): List<PeerAddr> = runCatching {
        DatagramSocket().use { socket ->
            socket.soTimeout = 8000
            val addr = InetSocketAddress(InetAddress.getByName(host), port)
            val tid = Random.nextInt()
            val connect = ByteArray(16)
            writeLong(connect, 0, MAGIC)
            writeInt(connect, 8, 0)
            writeInt(connect, 12, tid)
            socket.send(DatagramPacket(connect, connect.size, addr))

            val respBuf = ByteArray(1024)
            val pkt = DatagramPacket(respBuf, respBuf.size)
            socket.receive(pkt)
            val action = readInt(respBuf, 0)
            if (action != 0) return emptyList()
            val connectionId = readLong(respBuf, 8)

            val announce = ByteArray(98)
            writeLong(announce, 0, connectionId)
            writeInt(announce, 8, 1)
            writeInt(announce, 12, tid)
            System.arraycopy(infoHash, 0, announce, 16, 20)
            System.arraycopy(LOCAL_PEER_ID, 0, announce, 36, 20)
            writeLong(announce, 56, 0)
            writeLong(announce, 64, left)
            writeLong(announce, 72, 0)
            writeInt(announce, 80, 2) // started
            writeInt(announce, 84, 0)
            writeInt(announce, 88, 0)
            writeInt(announce, 92, 200)
            writeInt(announce, 94, 0)
            writeShort(announce, 96, peerPort)
            socket.send(DatagramPacket(announce, announce.size, addr))

            val resp2 = ByteArray(4096)
            val pkt2 = DatagramPacket(resp2, resp2.size)
            socket.receive(pkt2)
            val len = pkt2.length
            if (len < 20) return emptyList()
            val peersRaw = ByteArray(len - 20)
            System.arraycopy(resp2, 20, peersRaw, 0, peersRaw.size)
            parseCompactPeers(peersRaw)
        }
    }.getOrDefault(emptyList())

    private fun writeLong(b: ByteArray, off: Int, v: Long) {
        b[off] = (v shr 56).toByte(); b[off + 1] = (v shr 48).toByte(); b[off + 2] = (v shr 40).toByte(); b[off + 3] = (v shr 32).toByte()
        b[off + 4] = (v shr 24).toByte(); b[off + 5] = (v shr 16).toByte(); b[off + 6] = (v shr 8).toByte(); b[off + 7] = v.toByte()
    }

    private fun writeInt(b: ByteArray, off: Int, v: Int) {
        b[off] = (v shr 24).toByte(); b[off + 1] = (v shr 16).toByte(); b[off + 2] = (v shr 8).toByte(); b[off + 3] = v.toByte()
    }

    private fun writeShort(b: ByteArray, off: Int, v: Int) {
        b[off] = (v shr 8).toByte(); b[off + 1] = v.toByte()
    }

    private fun readInt(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xFF) shl 24) or ((b[off + 1].toInt() and 0xFF) shl 16) or
            ((b[off + 2].toInt() and 0xFF) shl 8) or (b[off + 3].toInt() and 0xFF)

    private fun readLong(b: ByteArray, off: Int): Long =
        (readInt(b, off).toLong() shl 32) or (readInt(b, off + 4).toLong() and 0xFFFFFFFFL)
}

// ============================ Peer wire (BEP-3 / BEP-10) ============================

internal class BtWire(
    private val addr: PeerAddr,
    private val infoHash: ByteArray,
) : AutoCloseable {

    private val socket = Socket()
    private var din: DataInputStream? = null
    private var dout: DataOutputStream? = null

    @Volatile
    var utMetadataId: Int = -1

    @Volatile
    private var utPexId: Int = -1

    private val pexQueue = java.util.concurrent.ConcurrentLinkedQueue<PeerAddr>()

    /** 取走对端通过 ut_pex 告知的 peer（BEP-11）。 */
    fun pollPexPeers(): List<PeerAddr> {
        val out = ArrayList<PeerAddr>()
        while (true) {
            out += pexQueue.poll() ?: break
        }
        return out
    }

    /** 正确的 BEP-10 扩展握手 bencode（声明 ut_metadata 与 ut_pex）。 */
    fun sendExtendedHandshake(port: Int = 6881) {
        val payload = ("d1:md11:ut_metadatai1e6:ut_pexi1ee1:pi" + port + "ee").toByteArray(Charsets.US_ASCII)
        sendExtended(0, payload)
    }

    fun connect(timeoutMs: Int = 8000): Boolean = runCatching {
        socket.connect(InetSocketAddress(addr.host, addr.port), timeoutMs)
        socket.soTimeout = timeoutMs
        din = DataInputStream(socket.getInputStream().buffered())
        dout = DataOutputStream(socket.getOutputStream())
        true
    }.getOrDefault(false)

    fun handshake(): Boolean {
        val d = din ?: return false
        val o = dout ?: return false
        return runCatching {
            d.readFully(ByteArray(1).also { it[0] = 19 })
            val proto = ByteArray(19)
            d.readFully(proto)
            if (String(proto) != "BitTorrent protocol") return false
            val reserved = ByteArray(8)
            d.readFully(reserved)
            val remoteHash = ByteArray(20)
            d.readFully(remoteHash)
            val remoteId = ByteArray(20)
            d.readFully(remoteId)

            val out = ByteArray(1 + 19 + 8 + 20 + 20)
            out[0] = 19
            System.arraycopy("BitTorrent protocol".toByteArray(), 0, out, 1, 19)
            val res = ByteArray(8)
            res[5] = (res[5].toInt() or 0x10).toByte() // 支持扩展协议(BEP-10)
            System.arraycopy(res, 0, out, 20, 8)
            System.arraycopy(infoHash, 0, out, 28, 20)
            System.arraycopy(LOCAL_PEER_ID, 0, out, 48, 20)
            o.write(out)
            o.flush()
            System.arraycopy(remoteHash, 0, infoHash, 0, 0) // 保留校验位，无需使用
            true
        }.getOrDefault(false)
    }

    fun sendExtended(extId: Int, payload: ByteArray) {
        val o = dout ?: return
        val len = 2 + payload.size
        o.writeInt(len)
        o.writeByte(20)
        o.writeByte(extId)
        o.write(payload)
        o.flush()
    }

    fun sendInterested() {
        val o = dout ?: return
        o.writeInt(1); o.writeByte(2); o.flush()
    }

    fun sendRequest(index: Int, begin: Int, length: Int) {
        val o = dout ?: return
        o.writeInt(13); o.writeByte(6); o.writeInt(index); o.writeInt(begin); o.writeInt(length); o.flush()
    }

    data class Msg(val id: Int, val payload: ByteArray)

    fun readMessage(): Msg? {
        val d = din ?: return null
        return runCatching {
            val len = d.readInt()
            if (len <= 0 || len > 64 * 1024) return null
            val body = ByteArray(len)
            d.readFully(body)
            val msg = Msg(body[0].toInt(), if (len > 1) body.copyOfRange(1, len) else ByteArray(0))
            if (msg.id == 20 && msg.payload.isNotEmpty()) handleExtended(msg.payload)
            msg
        }.getOrNull()
    }

    private fun handleExtended(payload: ByteArray) {
        val sub = payload[0].toInt()
        val body = if (payload.size > 1) payload.copyOfRange(1, payload.size) else return
        if (sub == 0) {
            val decoded = TorrentParser.Bencode.decode(body) as? Map<*, *> ?: return
            val m = decoded["m"] as? Map<*, *> ?: return
            (m["ut_pex"] as? Number)?.let { utPexId = it.toInt() }
            return
        }
        if (utPexId > 0 && sub == utPexId) {
            val decoded = TorrentParser.Bencode.decode(body) as? Map<*, *> ?: return
            (decoded["added"] as? ByteArray)?.let { raw -> pexQueue += parseCompactPeers(raw) }
        }
    }

    override fun close() {
        runCatching { socket.close() }
    }
}

// ============================ 磁力元数据解析（BEP-9） ============================

object MagnetMetadata {

    /**
     * 通过 tracker + DHT 找 peer，再用 ut_metadata 扩展拉取 info 字典原始字节。
     * 返回的字节必须满足 SHA-1 == infoHash，这是元数据可信的唯一标准。
     */
    fun resolve(
        infoHash: ByteArray,
        trackers: List<String>,
        timeoutMs: Long = 60_000L,
        onProgress: (String) -> Unit = {},
    ): ByteArray? {
        val deadline = System.currentTimeMillis() + timeoutMs
        val peers = LinkedHashSet<PeerAddr>()

        onProgress("查询 Tracker 获取 Peer…")
        peers += HttpTracker.announce(trackers, infoHash, 6881, 0)
        for (t in trackers) {
            val host = trackerHost(t) ?: continue
            if (!t.startsWith("udp", ignoreCase = true)) continue
            runCatching { peers += UdpTracker.announce(host.first, host.second, infoHash, 6881, 0) }
        }

        if (peers.isEmpty()) {
            onProgress("Tracker 无结果，改用 DHT 搜索…")
            runCatching { peers += DhtClient(infoHash).findPeers(deadline) }
        }

        onProgress("发现 ${peers.size} 个候选 Peer，尝试拉取种子元数据…")
        var attempts = 0
        for (peer in peers) {
            if (System.currentTimeMillis() > deadline) break
            attempts++
            val meta = runCatching { fetchMetadata(peer, infoHash, deadline) }.getOrNull()
            if (meta != null) return meta
            if (attempts >= 60) break
        }
        return null
    }

    /** 只做“找 Peer”，供下载阶段周期性补充节点。 */
    fun gatherPeers(infoHash: ByteArray, trackers: List<String>, deadlineMs: Long): List<PeerAddr> {
        val peers = LinkedHashSet<PeerAddr>()
        runCatching { peers += HttpTracker.announce(trackers, infoHash, 6881, 0) }
        trackers.filter { it.startsWith("udp", ignoreCase = true) }.forEach { t ->
            trackerHost(t)?.let { host ->
                runCatching { peers += UdpTracker.announce(host.first, host.second, infoHash, 6881, 0) }
            }
        }
        if (peers.isEmpty()) {
            val deadline = System.currentTimeMillis() + deadlineMs
            runCatching { peers += DhtClient(infoHash).findPeers(deadline) }
        }
        return peers.toList()
    }

    private fun trackerHost(uri: String): Pair<String, Int>? = runCatching {
        val u = URL(uri)
        Pair(u.host, if (u.port > 0) u.port else 1337)
    }.getOrNull()

    private fun fetchMetadata(peer: PeerAddr, infoHash: ByteArray, deadline: Long): ByteArray? {
        BtWire(peer, infoHash).use { wire ->
            if (!wire.connect()) return null
            if (!wire.handshake()) return null

            // BEP-10 扩展握手：声明支持 ut_metadata
            wire.sendExtendedHandshake(6881)   // 修正 bencode 并声明 ut_pex

            val started = System.currentTimeMillis()
            var totalSize = -1
            var pieceSize = MAX_METADATA_PIECE
            val pieces = HashMap<Int, ByteArray>()
            var requestedPieces = 0

            while (System.currentTimeMillis() < deadline && System.currentTimeMillis() - started < 25_000L) {
                val msg = wire.readMessage() ?: break
                when (msg.id) {
                    20 -> {
                        val ext = if (msg.payload.isNotEmpty()) msg.payload[0].toInt() else -1
                        val body = if (msg.payload.size > 1) msg.payload.copyOfRange(1, msg.payload.size) else ByteArray(0)
                        val decoded = TorrentParser.Bencode.decode(body) as? Map<*, *> ?: continue
                        if (ext == 0) {
                            val m = decoded["m"] as? Map<*, *>
                            val id = (m?.get("ut_metadata") as? Number)?.toInt() ?: continue
                            wire.utMetadataId = id
                            wire.sendExtended(id, "d8:msg_typei0e5:piecei0ee".toByteArray())
                            requestedPieces = 1
                        } else {
                            val msgType = (decoded["msg_type"] as? Number)?.toInt() ?: continue
                            val piece = (decoded["piece"] as? Number)?.toInt() ?: continue
                            when (msgType) {
                                1 -> {
                                    if (totalSize < 0) totalSize = (decoded["total_size"] as? Number)?.toInt() ?: -1
                                    // 扩展消息体 = bencode 字典后面紧跟原始分片
                                    val dataStart = body.size - (body.size - findPayloadStart(body))
                                    val payloadStart = findPayloadStart(body)
                                    val raw = if (payloadStart > 0) body.copyOfRange(payloadStart, body.size) else ByteArray(0)
                                    if (raw.isNotEmpty()) pieces[piece] = raw
                                    val need = if (totalSize > 0) (totalSize + pieceSize - 1) / pieceSize else 1
                                    if (pieces.size < need) {
                                        val next = (0 until need).firstOrNull { it !in pieces } ?: -1
                                        if (next >= 0) {
                                            wire.sendExtended(wire.utMetadataId, "d8:msg_typei0e5:piecei${next}ee".toByteArray())
                                            requestedPieces++
                                        }
                                    }
                                    if (totalSize > 0 && pieces.keys.count { pieces[it] != null } >= need) {
                                        val joined = assemble(pieces, need)
                                        if (joined != null && sha1(joined).contentEquals(infoHash)) return joined
                                    }
                                }
                                2 -> return null
                            }
                        }
                    }
                }
                if (requestedPieces > 0 && System.currentTimeMillis() - started > 20_000L) break
            }
        }
        return null
    }

    private fun assemble(pieces: Map<Int, ByteArray>, count: Int): ByteArray? {
        val out = ByteArray(pieces.values.sumOf { it.size })
        var off = 0
        for (i in 0 until count) {
            val part = pieces[i] ?: return null
            System.arraycopy(part, 0, out, off, part.size)
            off += part.size
        }
        return out
    }

    /** 找到扩展消息中 bencode 字典结束位置，其后即为原始分片数据。 */
    private fun findPayloadStart(body: ByteArray): Int {
        var depth = 0
        var i = 0
        while (i < body.size) {
            when (body[i].toInt().toChar()) {
                'd', 'l' -> { depth++; i++ }
                'e' -> { depth--; i++; if (depth == 0) return i }
                'i' -> { i++; while (i < body.size && body[i].toInt().toChar() != 'e') i++; i++ }
                in '0'..'9' -> {
                    val numStart = i
                    while (i < body.size && body[i].toInt().toChar() in '0'..'9') i++
                    if (i >= body.size || body[i].toInt().toChar() != ':') return -1
                    val len = String(body, numStart, i - numStart, Charsets.US_ASCII).toIntOrNull() ?: return -1
                    i += 1 + len
                }
                else -> return -1
            }
        }
        return -1
    }
}
