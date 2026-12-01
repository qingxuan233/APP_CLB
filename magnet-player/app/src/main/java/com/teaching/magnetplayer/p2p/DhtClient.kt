package com.teaching.magnetplayer.p2p

import com.teaching.magnetplayer.util.TorrentParser
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import kotlin.random.Random

/**
 * DHT（BEP-5）并发查询实现。
 *
 * 旧版是「逐个节点串行查询 + 5 秒超时」：40 个节点最坏 200 秒，
 * 实测常常一个 peer 都拿不到。本版改为：
 *  1. 一轮内先并发发出所有 query（fire-and-forget）；
 *  2. 用 1.2 秒的短窗口收集响应，收齐或超时都进入下一轮；
 *  3. 最多 3 轮，节点表去重，向上限 400 节点收敛。
 */
internal class DhtClient(private val infoHash: ByteArray) {

    private val selfId = Random.nextBytes(20)

    fun findPeers(deadline: Long): List<PeerAddr> {
        val peers = LinkedHashSet<PeerAddr>()
        val seen = HashSet<String>()
        val frontier = ArrayList<Pair<String, Int>>().apply { addAll(BOOTSTRAP) }

        DatagramSocket().use { socket ->
            socket.soTimeout = 1200
            var round = 0
            while (System.currentTimeMillis() < deadline && round < 3) {
                val batch = ArrayList<Pair<String, Int>>()
                val it = frontier.iterator()
                while (it.hasNext() && batch.size < 24) {
                    val node = it.next()
                    it.remove()
                    if (!seen.add(node.first + ":" + node.second)) continue
                    batch += node
                }
                if (batch.isEmpty()) break

                // 1) 并发发出
                for ((host, port) in batch) {
                    if (System.currentTimeMillis() >= deadline) break
                    runCatching {
                        val query = buildGetPeers()
                        socket.send(
                            DatagramPacket(
                                query, query.size,
                                InetSocketAddress(InetAddress.getByName(host), port),
                            )
                        )
                    }
                }

                // 2) 短窗口收集
                val windowEnd = minOf(deadline, System.currentTimeMillis() + 1500L)
                var answers = 0
                val buf = ByteArray(4096)
                while (System.currentTimeMillis() < windowEnd && answers < batch.size) {
                    val packet = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(packet)
                    } catch (_: SocketTimeoutException) {
                        break
                    }
                    answers++
                    runCatching {
                        val decoded = TorrentParser.Bencode.decode(buf.copyOf(packet.length)) as? Map<*, *>
                            ?: return@runCatching
                        val r = decoded["r"] as? Map<*, *> ?: return@runCatching
                        (r["values"] as? List<*>)?.forEach { value ->
                            (value as? ByteArray)?.let { peers += parseCompactPeers(it) }
                        }
                        (r["nodes"] as? ByteArray)?.let { raw -> addNodes(raw, frontier, seen) }
                    }
                }
                round++
            }
        }
        return peers.toList()
    }

    private fun addNodes(raw: ByteArray, frontier: MutableList<Pair<String, Int>>, seen: Set<String>) {
        var i = 0
        while (i + 25 < raw.size && frontier.size + seen.size < 400) {
            val ip = (raw[i].toInt() and 0xFF).toString() + "." +
                (raw[i + 1].toInt() and 0xFF) + "." +
                (raw[i + 2].toInt() and 0xFF) + "." +
                (raw[i + 3].toInt() and 0xFF)
            val port = ((raw[i + 24].toInt() and 0xFF) shl 8) or (raw[i + 25].toInt() and 0xFF)
            if (port in 1..65535) frontier += Pair(ip, port)
            i += 26
        }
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
        /** 多个公共路由节点：任一可达即可进入 DHT。 */
        private val BOOTSTRAP = listOf(
            Pair("router.bittorrent.com", 6881),
            Pair("dht.transmissionbt.com", 6881),
            Pair("router.utorrent.com", 6881),
            Pair("dht.libtorrent.org", 25401),
            Pair("router.bitcomet.com", 6881),
            Pair("dht.aelitis.com", 6881),
        )
    }
}
