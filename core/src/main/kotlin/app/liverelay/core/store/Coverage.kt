package app.liverelay.core.store

/** Which part of a LIVE was watched, by whom. Built only from recorded monitoring spans. */
data class Coverage(val segments: List<Segment>, val startKnown: Boolean,
    /** False when recording stopped first: how much came after that is not known. */
    val endKnown: Boolean = true) {
    enum class Kind { LOCAL, PEER, NONE }
    data class Segment(val from: Long, val to: Long, val kind: Kind) { val length get() = to - from }

    private val total = segments.sumOf { it.length }.coerceAtLeast(1)
    private fun share(k: Kind) = segments.filter { it.kind == k }.sumOf { it.length }.toDouble() / total
    val local get() = share(Kind.LOCAL)
    val peer get() = share(Kind.PEER)
    val none get() = share(Kind.NONE)
    val gaps get() = segments.filter { it.kind == Kind.NONE }

    /** Full only when nothing is missing AND we know when the LIVE started and that we were there until its end. */
    val complete get() = segments.isNotEmpty() && startKnown && endKnown && gaps.isEmpty()

    companion object {
        /** Gaps shorter than this are reconnect jitter, not missing coverage. */
        const val TOLERANCE_MS = 2_000L

        fun compute(local: List<LongRange>, peer: List<LongRange>, liveStart: Long?, end: Long): Coverage {
            val all = local + peer
            if (all.isEmpty()) return Coverage(emptyList(), liveStart != null)
            val start = liveStart?.let { minOf(it, all.minOf { r -> r.first }) } ?: all.minOf { it.first }
            val stop = maxOf(end, all.maxOf { it.last })
            val points = (all.flatMap { listOf(it.first, it.last) } + start + stop).filter { it in start..stop }.distinct().sorted()
            val out = ArrayList<Segment>()
            for ((a, b) in points.zipWithNext()) {
                val mid = a + (b - a) / 2
                var kind = when {
                    local.any { mid in it } -> Kind.LOCAL
                    peer.any { mid in it } -> Kind.PEER
                    else -> Kind.NONE
                }
                if (kind == Kind.NONE && b - a <= TOLERANCE_MS && out.isNotEmpty()) kind = out.last().kind
                if (out.isNotEmpty() && out.last().kind == kind) out[out.size - 1] = out.last().copy(to = b) else out += Segment(a, b, kind)
            }
            return Coverage(out, liveStart != null)
        }
    }
}
