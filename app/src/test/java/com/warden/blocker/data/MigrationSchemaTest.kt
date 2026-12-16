package com.warden.blocker.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Checks the migrations against the schemas Room exported (app/schemas): every column a version
 * adds is added by exactly one ALTER TABLE with the same type, nullability and default, and nothing
 * else changes — so an older database opens as a valid newer one and keeps all its rows. (The full
 * on-device check is androidTest/MigrationTest, which needs a phone or emulator.)
 */
class MigrationSchemaTest {

    private data class Column(val affinity: String, val notNull: Boolean, val default: String?)

    private fun schema(version: Int): Map<String, Map<String, Column>> {
        val dir = listOf("schemas", "app/schemas").map { File(it, "com.warden.blocker.data.WardenDatabase") }
            .first { it.isDirectory }
        val db = JSONObject(File(dir, "$version.json").readText()).getJSONObject("database")
        val entities = db.getJSONArray("entities")
        return (0 until entities.length()).associate { i ->
            val e = entities.getJSONObject(i)
            val fields = e.getJSONArray("fields")
            e.getString("tableName") to (0 until fields.length()).associate { j ->
                val f = fields.getJSONObject(j)
                f.getString("columnName") to Column(
                    f.getString("affinity"),
                    f.optBoolean("notNull", false),
                    if (f.has("defaultValue")) f.getString("defaultValue") else null,
                )
            }
        }
    }

    private val alter = Regex("""ALTER TABLE (\w+) ADD COLUMN (\w+) (\w+)( NOT NULL)?(?: DEFAULT (\S+))?""")

    /** [ignoreDefaults]: Room exports no default for a Kotlin default value; SQLite needs one for NOT NULL. */
    private fun addsExactlyTheNewColumns(from: Int, to: Int, statements: List<String>, ignoreDefaults: Boolean = false) {
        val old = schema(from)
        val new = schema(to)
        assertEquals("no table added or removed", old.keys, new.keys)

        val expected = new.flatMap { (table, cols) ->
            cols.filterKeys { it !in old.getValue(table) }.map { (name, col) -> Triple(table, name, col) }
        }.toSet()
        val migrated = statements.map { sql ->
            val m = alter.matchEntire(sql) ?: error("Unexpected statement: $sql")
            val (table, name, type, notNull, default) = m.destructured
            Triple(table, name, Column(type, notNull.isNotEmpty(), default.ifEmpty { null }?.trim('\'')?.takeIf { !ignoreDefaults }))
        }.toSet()
        assertEquals(expected, migrated)
        assertEquals("one statement per column", statements.size, migrated.size)

        // Existing columns are untouched.
        old.forEach { (table, cols) -> cols.forEach { (name, col) -> assertEquals("$table.$name", col, new.getValue(table)[name]) } }
    }

    @Test fun migration2to3AddsExactlyTheNewColumns() = addsExactlyTheNewColumns(2, 3, WardenDatabase.MIGRATION_2_3_SQL)

    @Test fun migration3to4AddsExactlyTheNewColumn() =
        addsExactlyTheNewColumns(3, 4, WardenDatabase.MIGRATION_3_4_SQL, ignoreDefaults = true)

    @Test fun existingEntriesStayOnlyWhenSwitchedOn() {
        assertTrue(WardenDatabase.MIGRATION_3_4_SQL.single().endsWith("alwaysBlocked INTEGER NOT NULL DEFAULT 0"))
    }

    @Test fun newColumnsAreOptionalSoOldRowsStayValid() {
        WardenDatabase.MIGRATION_2_3_SQL.forEach { assertTrue(it, !it.contains("NOT NULL")) }
    }
}
