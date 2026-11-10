package zone.gtfs.wifi

import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import zone.gtfs.wifi.data.MIGRATION_1_2_SQL

class MigrationTest {
    private fun schema(version: Int): JsonObject =
        Json.parseToJsonElement(File("schemas/zone.gtfs.wifi.data.AppDatabase/$version.json").readText())
            .jsonObject.getValue("database").jsonObject

    /** An empty database with the tables and indices of the exported schema [version]. */
    private fun create(version: Int): Connection {
        val db = DriverManager.getConnection("jdbc:sqlite::memory:")
        db.createStatement().use { st ->
            for (entity in schema(version).getValue("entities").jsonArray) {
                val e = entity.jsonObject
                val table = e.getValue("tableName").jsonPrimitive.content
                st.execute(e.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                for (index in e["indices"]?.jsonArray.orEmpty()) {
                    st.execute(index.jsonObject.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                }
            }
        }
        return db
    }

    private fun Connection.rows(sql: String): List<List<Any?>> = createStatement().use { st ->
        st.executeQuery(sql).use { rs ->
            val n = rs.metaData.columnCount
            buildList { while (rs.next()) add((1..n).map { rs.getObject(it) }) }
        }
    }

    private fun Connection.exec(sql: String) = createStatement().use { it.execute(sql) }

    /** Columns, foreign keys and indices of [table], as Room compares them. */
    private fun Connection.shape(table: String) = listOf(
        rows("PRAGMA table_info(`$table`)").map { it.drop(1) }.sortedBy { it[0].toString() },
        rows("PRAGMA foreign_key_list(`$table`)").map { it.drop(2) },
        rows("PRAGMA index_list(`$table`)").map { it.drop(1) }.sortedBy { it[0].toString() },
    )

    @Test
    fun migratesVersion1Sessions() {
        val db = create(1)
        db.exec(
            "INSERT INTO sessions (id, kind, state, startedAt, endedAt, title, tripJson, reportsJson) " +
                "VALUES ('s1', 'trip', 'ENDED', 1000, 2000, 'S7: A to B', '{\"x\":1}', '{}')",
        )
        db.exec("INSERT INTO samples (sessionId, t, lat, lon, acc, wifiConnected) VALUES ('s1', 1500, 52.5, 13.4, 5.0, 0)")
        db.exec("INSERT INTO net_tests (sessionId, t, transport, reachable) VALUES ('s1', 1500, 'cell', 1)")

        // Room migrates in a transaction, before it turns foreign keys on.
        db.autoCommit = false
        MIGRATION_1_2_SQL.forEach { db.exec(it) }
        db.commit()
        db.autoCommit = true
        db.exec("PRAGMA foreign_keys = ON")

        val expected = create(2)
        for (table in listOf("sessions", "samples", "net_tests")) {
            assertEquals(table, expected.shape(table), db.shape(table))
        }
        assertEquals(emptyList<Any>(), db.rows("PRAGMA foreign_key_check"))

        val s = db.rows("SELECT kind, state, title, tripJson, legJson, alightingStopId FROM sessions WHERE id = 's1'").single()
        assertEquals(listOf<Any?>("trip", "ENDED", "S7: A to B", "{\"x\":1}"), s.take(4))
        assertNull(s[4])
        assertNull(s[5])
        assertEquals(1, db.rows("SELECT * FROM samples WHERE sessionId = 's1'").size)
        assertEquals(1, db.rows("SELECT * FROM net_tests WHERE sessionId = 's1'").size)

        // A null kind is allowed now, and deletes still cascade.
        db.exec("INSERT INTO sessions (id, kind, state, startedAt, title) VALUES ('s2', NULL, 'RECORDING', 3000, '')")
        db.exec("DELETE FROM sessions WHERE id = 's1'")
        assertEquals(0, db.rows("SELECT * FROM samples").size)
        db.close()
        expected.close()
    }
}
