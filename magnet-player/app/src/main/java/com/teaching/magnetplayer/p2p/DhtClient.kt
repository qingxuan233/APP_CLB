package com.teaching.magnetplayer.p2p

import com.teaching.magnetplayer.util.TorrentParser
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import kotlin.random.Random

/** 极简 DHT（BEP-5）：只做 get_peers，用于无 tracker 的磁力链接找 Peer。 */
internal class DhtClient(private val infoHash: ByteArray) {

    private val selfId = Random.nextBytes(20)

    fun findPeers(deadline: Long): List<PeerAddr> {
        val peers = mutableListOf<PeerAddr>()
        val frontier = mutableListOf<Pair<String, Int>>()
        frontier += BOOTSTRAP
        val seen = HashSet<String>()

        DatagramSocket().use { socket ->
            socket.soTimeout = 5000
            repeat(3) {
                if (System.currentTimeMillis() >= deadline || frontier.isEmpty()) return@repeat
                val batch = frontier.filter { seen.add("${it.first}:${it.second}") }.take(40)
                for ((host, port) in batch) {
                    if (System.currentTimeMillis() >= deadline) break
                    runCatching {
                        val query = buildGetPeers()
                        socket.send(DatagramPacket(query, query.size, InetSocketAddress(InetAddress.getByName(host), port)))
                        val buf = ByteArray(4096)
                        val packet = DatagramPacket(buf, buf.size)
                        socket.receive(packet)
                        val decoded = TorrentParser.Bencode.decode(buf.copyOf(packet.length)) as? Map<*, *> ?: return@runCatching
                        val r = decoded["r"] as? Map<*, *> ?: return@runCatching
                        (r["values"] as? List<*>)?.forEach { value ->
                            (value as? ByteArray)?.let { peers += parseCompactPeers(it) }
                        }
                        (r["nodes"] as? ByteArray)?.let { raw ->
                            var i = 0
                            while (i + 25 < raw.size && frontier.size < 400) {
                                val ip = "${raw[i].toInt() and 0xFF}.${raw[i + 1].toInt() and 0xFF}." +
                                    "${raw[i + 2].toInt() and 0xFF}.${raw[i + 3].toInt() and 0xFF}"
                                val p = ((raw[i + 24].toInt() and 0xFF) shl 8) or (raw[i + 25].toInt() and 0xFF)
                                if (p in 1..65535) frontier += Pair(ip, p)
                                i += 26
                            }
                        }
                    }
                }
            }
        }
        return peers.distinct()
    }

    private fun buildGetPeers(): ByteArray {
        val bos = ByteArrayOutputStream()
        bos.write("d1:ad2:id20:".toByteArray())
        bos.write(selfId)
        bos.write("9:info_hash20:".toByteArray())
        bos.write(infoHash)
        bos.write("e1:q9:get_peers1:t2:aa1:y1:qe".toByteArray())
        return bos.toByteArray()
    }

    companion object {
        private val BOOTSTRAP = listOf(
            Pair("router.bittorrent.com", 6881),
            Pair("dht.transmissionbt.com", 6881),
            Pair("router.utorrent.com", 6881),
            Pair("dht.aelitis.com", 6881),
        )
    }
}
