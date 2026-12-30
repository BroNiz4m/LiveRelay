package app.liverelay.core

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.liverelay.core.model.*
import app.liverelay.core.proto.Normalizer
import app.liverelay.core.store.LiveStore
import app.liverelay.db.LiveDb
import java.util.Properties

const val T0 = 1_790_000_000_000L
const val ROOM = "7000000000000000001"

fun memoryStore(device: String = "dev-a", mode: Mode = Mode.PRODUCTION, clock: () -> Long = { T0 + 3_600_000 }): LiveStore {
    val d = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties()); LiveDb.Schema.create(d)
    return LiveStore(d, mode, device, "test", clock)
}

fun fileStore(path: String, device: String = "dev-a", clock: () -> Long = { T0 + 3_600_000 }): LiveStore =
    app.liverelay.jdbc.JdbcStores.open(java.io.File(path), Mode.PRODUCTION, device, "test", clock)

fun LiveStore.open(startedAt: Long? = T0) = openSession(ROOM, "streamer", "999", null, startedAt)
fun LiveStore.feed(id: String, raws: List<RawMessage>, batch: Int = 200) { val n = Normalizer(deviceId); raws.chunked(batch).forEach { ingest(id, it, n) } }

/** Everything the user sees, as text, for comparing two stores. */
fun LiveStore.fingerprint(id: String): String =
    gifters(id).joinToString("\n") { "${it.user_id}|${it.nickname}|${it.gift_count}|${it.total_coins}|${it.first_gift_at}|${it.last_gift_at}" } +
        "\n--\n" + allTransactions(id).joinToString("\n") { "${it.tx_key}|${it.quantity}|${it.unit_coins}|${it.first_time}|${it.last_time}" } +
        "\n--\n" + stats(id).let { "${it.uniqueGifters}|${it.giftCount}|${it.giftCoins}|${it.follows}|${it.shares}|${it.subscriptions}|${it.likesRoomTotal}|${it.viewersPeak}" }
