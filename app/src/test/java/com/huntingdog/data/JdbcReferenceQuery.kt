// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.data

import com.huntingdog.data.atlas.ReferenceQuery
import java.io.File
import java.sql.Connection
import java.sql.DriverManager

val repoRoot: File get() = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
    .first { File(it, "schemas/atlas_ref.sql").isFile }

class JdbcReferenceQuery(val connection: Connection) : ReferenceQuery {
    override fun rows(sql: String, args: List<String>): List<Map<String, String?>> =
        connection.prepareStatement(sql).use { statement ->
            args.forEachIndexed { index, value -> statement.setString(index + 1, value) }
            statement.executeQuery().use { result ->
                buildList {
                    while (result.next()) {
                        add((1..result.metaData.columnCount).associate {
                            result.metaData.getColumnLabel(it) to result.getString(it)
                        })
                    }
                }
            }
        }

    override fun close() = connection.close()

    companion object {
        fun seed(): JdbcReferenceQuery = JdbcReferenceQuery(DriverManager.getConnection(
            "jdbc:sqlite:file:${File(repoRoot, "app/src/main/assets/db/atlas_ref_seed.db").invariantSeparatorsPath}?mode=ro"
        ))

        fun layerCatalog(): JdbcReferenceQuery = JdbcReferenceQuery(DriverManager.getConnection(
            "jdbc:sqlite:file:${File(repoRoot, "app/src/main/assets/db/layer_catalog_seed.db").invariantSeparatorsPath}?mode=ro"
        ))

        fun vault(): JdbcReferenceQuery {
            val query = JdbcReferenceQuery(DriverManager.getConnection("jdbc:sqlite::memory:"))
            val buffer = StringBuilder()
            File(repoRoot, "schemas/field_vault.sql").readLines().forEach { line ->
                val text = line.substringBefore("--").trim()
                if (text.isNotEmpty()) {
                    buffer.append(text).append('\n')
                    val trigger = buffer.trimStart().startsWith("CREATE TRIGGER", ignoreCase = true)
                    if ((!trigger && text.endsWith(";")) || (trigger && text.equals("END;", ignoreCase = true))) {
                        query.connection.createStatement().use { it.executeUpdate(buffer.toString()) }
                        buffer.clear()
                    }
                }
            }
            check(buffer.isBlank())
            return query
        }
    }
}
