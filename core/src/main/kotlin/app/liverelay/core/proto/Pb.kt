package app.liverelay.core.proto

import java.io.ByteArrayOutputStream

/**
 * Minimal protobuf wire-format reader. We only need a few fields of TikTok's messages, and TikTok adds
 * fields without notice, so unknown fields are simply kept and ignored.
 */
class Pb private constructor(private val fields: Map<Int, List<Any>>) {
    fun long(n: Int): Long? = fields[n]?.lastOrNull { it is Long } as Long?
    fun int(n: Int): Int? = long(n)?.toInt()
    fun bool(n: Int): Boolean = (long(n) ?: 0L) != 0L
    fun bytes(n: Int): ByteArray? = fields[n]?.lastOrNull { it is ByteArray } as ByteArray?
    fun str(n: Int): String? = bytes(n)?.toString(Charsets.UTF_8)?.takeIf { it.isNotEmpty() }
    fun msg(n: Int): Pb? = bytes(n)?.let { parse(it) }
    fun all(n: Int): List<ByteArray> = fields[n]?.filterIsInstance<ByteArray>() ?: emptyList()

    /** 64-bit id as text; null when absent or zero. */
    fun id(n: Int): String? = long(n)?.takeIf { it != 0L }?.toString()

    companion object {
        fun parse(b: ByteArray): Pb {
            val out = HashMap<Int, MutableList<Any>>()
            var p = 0
            fun varint(): Long {
                var r = 0L; var shift = 0
                while (true) {
                    require(p < b.size && shift < 70) { "truncated or malformed varint at $p" }
                    val x = b[p++].toInt()
                    if (shift < 64) r = r or ((x and 0x7f).toLong() shl shift)
                    if (x and 0x80 == 0) return r
                    shift += 7
                }
            }
            while (p < b.size) {
                val tag = varint()
                val field = (tag ushr 3).toInt()
                require(field > 0) { "invalid field number at $p" }
                val value: Any = when ((tag and 7).toInt()) {
                    0 -> varint()
                    1 -> fixed(b, p, 8).also { p += 8 }
                    2 -> {
                        val n = varint()
                        require(n >= 0 && n <= b.size - p) { "length $n out of range at $p" }
                        b.copyOfRange(p, p + n.toInt()).also { p += n.toInt() }
                    }
                    5 -> fixed(b, p, 4).also { p += 4 }
                    else -> throw IllegalArgumentException("unsupported wire type ${tag and 7}")
                }
                out.getOrPut(field) { ArrayList(1) }.add(value)
            }
            return Pb(out)
        }

        private fun fixed(b: ByteArray, at: Int, n: Int): Long {
            require(at + n <= b.size) { "truncated fixed$n" }
            var r = 0L
            for (i in 0 until n) r = r or ((b[at + i].toLong() and 0xff) shl (8 * i))
            return r
        }
    }
}

/** Minimal protobuf writer, used for heartbeats, acknowledgements and the simulator. Zero values are omitted. */
class PbWriter {
    private val out = ByteArrayOutputStream()
    private fun varint(value: Long) {
        var v = value
        while (v and 0x7fL.inv() != 0L) { out.write(((v and 0x7f) or 0x80).toInt()); v = v ushr 7 }
        out.write(v.toInt())
    }
    fun long(n: Int, v: Long?) = apply { if (v != null && v != 0L) { varint((n.toLong() shl 3)); varint(v) } }
    fun int(n: Int, v: Int?) = long(n, v?.toLong())
    fun bool(n: Int, v: Boolean) = long(n, if (v) 1 else 0)
    fun bytes(n: Int, v: ByteArray?) = apply { if (v != null) { varint((n.toLong() shl 3) or 2); varint(v.size.toLong()); out.write(v, 0, v.size) } }
    fun str(n: Int, v: String?) = if (v.isNullOrEmpty()) this else bytes(n, v.toByteArray(Charsets.UTF_8))
    fun msg(n: Int, build: PbWriter.() -> Unit) = bytes(n, PbWriter().apply(build).toByteArray())
    fun toByteArray(): ByteArray = out.toByteArray()
}
