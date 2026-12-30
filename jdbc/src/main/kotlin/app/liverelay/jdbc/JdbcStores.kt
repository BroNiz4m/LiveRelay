package app.liverelay.jdbc

import app.cash.sqldelight.Query
import app.cash.sqldelight.driver.jdbc.ConnectionManager
import app.cash.sqldelight.driver.jdbc.JdbcDriver
import app.liverelay.core.model.Mode
import app.liverelay.core.store.LiveStore
import app.liverelay.db.LiveDb
import java.io.File
import java.sql.Connection
import java.sql.DriverManager

/**
 * One connection kept open for the life of the store. The stock file driver reopens the database for every
 * statement, which costs about 2 ms each; LiveStore already serialises access with a lock.
 */
class SingleConnectionDriver(url: String) : JdbcDriver() {
    private val connection: Connection = DriverManager.getConnection(url)
    override var transaction: ConnectionManager.Transaction? = null
    override fun getConnection() = connection
    override fun closeConnection(connection: Connection) {}
    override fun Connection.beginTransaction() { prepareStatement("BEGIN IMMEDIATE").use { it.execute() } }
    override fun Connection.endTransaction() { prepareStatement("COMMIT").use { it.execute() } }
    override fun Connection.rollbackTransaction() { prepareStatement("ROLLBACK").use { it.execute() } }
    override fun addListener(vararg queryKeys: String, listener: Query.Listener) {}
    override fun removeListener(vararg queryKeys: String, listener: Query.Listener) {}
    override fun notifyListeners(vararg queryKeys: String) {}
    override fun close() = connection.close()

    fun pragma(name: String, value: String? = null): String? = connection.createStatement().use { st ->
        if (st.execute("PRAGMA $name" + (value?.let { " = $it" } ?: ""))) st.resultSet.use { if (it.next()) it.getString(1) else null } else null
    }
}

class DatabaseTooNewException(val found: Long) : Exception("Database version $found was written by a newer LiveRelay")

object JdbcStores {
    /** Opens a database file, creating or migrating it. A copy is kept before any migration. */
    fun open(file: File, mode: Mode, deviceId: String, appVersion: String, clock: () -> Long = System::currentTimeMillis): LiveStore {
        file.absoluteFile.parentFile.mkdirs()
        val d = SingleConnectionDriver("jdbc:sqlite:${file.absolutePath}")
        try {
            d.pragma("journal_mode", "WAL"); d.pragma("synchronous", "NORMAL"); d.pragma("busy_timeout", "5000")
            val version = d.pragma("user_version")!!.toLong()
            val target = LiveDb.Schema.version
            if (version > target) throw DatabaseTooNewException(version)
            if (version < target) {
                if (version > 0) {
                    d.pragma("wal_checkpoint(TRUNCATE)")
                    file.copyTo(File(file.path + ".v$version.bak"), overwrite = true)
                }
                // DDL is transactional in SQLite: an interrupted migration leaves the old version intact.
                LiveDb(d).transaction {
                    if (version == 0L) LiveDb.Schema.create(d) else LiveDb.Schema.migrate(d, version, target)
                    d.pragma("user_version", target.toString())
                }
            }
            return LiveStore(d, mode, deviceId, appVersion, clock)
        } catch (e: Throwable) { d.close(); throw e }
    }
}
