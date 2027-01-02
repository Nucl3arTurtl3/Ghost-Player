package org.imdtv.iptvtv.cast

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException

/** Something at home that says it is there. [name] is its own, without the type; [facts] are what it tells of itself. */
data class AtHome(val name: String, val host: String, val port: Int, val facts: Map<String, String> = emptyMap())

/**
 * Asks the home network who offers a service (multicast DNS), and listens to the answers sent straight back. No Android in here: the
 * computer app uses it too, and it needs neither Google's services nor permission to hear every other device's talk.
 */
object Mdns {
    private val GROUP = InetAddress.getByAddress(byteArrayOf(224.toByte(), 0, 0, 251.toByte()))
    private const val PTR = 12; private const val TXT = 16; private const val SRV = 33; private const val A = 1

    internal class Found {
        val names = LinkedHashSet<String>()
        val places = HashMap<String, Pair<String, Int>>() // instance: host name and port
        val facts = HashMap<String, Map<String, String>>()
        val hosts = HashMap<String, String>()
        fun whole(type: String) = names.mapNotNull { n -> places[n]?.let { (h, p) -> hosts[h]?.let { AtHome(n.removeSuffix(".$type"), it, p, facts[n].orEmpty()) } } }
    }

    /** Listens for [ms]; [each] is told whenever there is more. Blocks. [type]: "_googlecast._tcp". */
    fun find(type: String, from: InetAddress?, ms: Long, to: InetSocketAddress = InetSocketAddress(GROUP, 5353), stop: () -> Boolean = { false }, each: (List<AtHome>) -> Unit = {}): List<AtHome> {
        val full = "$type.local"; val found = Found(); var said = emptyList<AtHome>()
        DatagramSocket(InetSocketAddress(from, 0)).use { s ->
            val begun = System.nanoTime(); fun gone() = (System.nanoTime() - begun) / 1_000_000
            val asks = ArrayDeque(listOf(0L, 700L, 2_000L, 4_500L)); val buf = ByteArray(9000)
            while (gone() < ms && !stop()) {
                if (asks.isNotEmpty() && gone() >= asks.first()) {
                    asks.removeFirst()
                    runCatching { send(s, to, listOf(full to PTR)) }
                    // Some answer with the name alone: the rest is asked for by name.
                    val more = found.names.filter { it !in found.places }.flatMap { listOf(it to SRV, it to TXT) } + found.places.values.map { it.first }.filter { it !in found.hosts }.map { it to A }
                    if (more.isNotEmpty()) runCatching { send(s, to, more) }
                }
                s.soTimeout = 250
                val p = DatagramPacket(buf, buf.size)
                try { s.receive(p) } catch (e: SocketTimeoutException) { continue }
                runCatching { read(buf, p.length, full, found) }
                val now = found.whole(full); if (now != said) { said = now; each(now) }
            }
        }
        return said
    }

    private fun send(s: DatagramSocket, to: InetSocketAddress, questions: List<Pair<String, Int>>) { val q = question(questions); s.send(DatagramPacket(q, q.size, to)) }

    internal fun question(l: List<Pair<String, Int>>): ByteArray = ByteArrayOutputStream().apply {
        write(byteArrayOf(0, 1, 0, 0, 0, l.size.toByte(), 0, 0, 0, 0, 0, 0))
        // The top bit asks for the answer to come straight here.
        for ((name, kind) in l) { labels(name, kind).forEach { b -> write(b.size); write(b) }; write(byteArrayOf(0, 0, kind.toByte(), 0x80.toByte(), 1)) }
    }.toByteArray()
    /** A device's own name is one label, dots and all. */
    private fun labels(name: String, kind: Int): List<ByteArray> {
        val i = if (kind == SRV || kind == TXT) name.indexOf("._").takeIf { it > 0 } else null
        return (if (i == null) name.split('.') else listOf(name.substring(0, i)) + name.substring(i + 1).split('.')).map { it.toByteArray() }
    }

    internal fun read(b: ByteArray, size: Int, type: String, into: Found) {
        var at = 0
        fun byte(): Int { if (at >= size) throw IOException("cut short"); return b[at++].toInt() and 255 }
        fun two() = byte() shl 8 or byte()
        fun name(): String {
            val s = StringBuilder(); var back = -1; var hops = 0
            while (true) {
                val n = byte()
                if (n == 0) break
                if (n and 0xC0 == 0xC0) { val to = n and 0x3F shl 8 or byte(); if (back < 0) back = at; if (++hops > 20 || to >= size) throw IOException("goes round"); at = to; continue }
                if (at + n > size) throw IOException("cut short")
                if (s.isNotEmpty()) s.append('.'); s.append(String(b, at, n)); at += n
            }
            if (back >= 0) at = back
            return s.toString()
        }
        two(); if (byte() and 0x80 == 0) return // a question
        byte(); val asked = two(); val answers = two() + two() + two()
        repeat(asked) { name(); two(); two() }
        repeat(answers) {
            val of = name(); val kind = two(); two(); two(); two(); val n = two(); val end = at + n
            if (end > size) throw IOException("cut short")
            when (kind) {
                PTR -> if (of.equals(type, true)) into.names += name()
                SRV -> { two(); two(); val port = two(); into.places[of] = name() to port }
                TXT -> { val m = LinkedHashMap<String, String>(); while (at < end) { val l = byte(); if (at + l > end) break; val t = String(b, at, l); at += l; if ('=' in t) m[t.substringBefore('=').lowercase()] = t.substringAfter('=') }; into.facts[of] = m }
                A -> if (n == 4) into.hosts[of] = InetAddress.getByAddress(b.copyOfRange(at, at + 4)).hostAddress!!
            }
            at = end
        }
    }
}
