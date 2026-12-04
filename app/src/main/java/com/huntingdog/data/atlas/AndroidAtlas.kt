package com.huntingdog.data.atlas

import android.content.Context
import android.util.AtomicFile
import java.io.File
import net.zetetic.database.sqlcipher.SQLiteDatabase

object AndroidAtlas {
    @Synchronized
    fun open(context: Context): AtlasRepository {
        System.loadLibrary("sqlcipher")
        // Reference packs are replaceable; never place user data here.
        val file = AtomicFile(File(context.noBackupFilesDir, "atlas_ref.db"))
        val output = file.startWrite()
        try {
            context.assets.open("db/atlas_ref_seed.db").use { it.copyTo(output) }
            file.finishWrite(output)
        } catch (failure: Exception) {
            file.failWrite(output)
            throw failure
        }
        val db = SQLiteDatabase.openDatabase(
            file.baseFile.path, null, SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS
        )
        return AtlasRepository(object : ReferenceQuery {
            override fun rows(sql: String, args: List<String>): List<Map<String, String?>> =
                db.rawQuery(sql, args.toTypedArray()).use { cursor ->
                    buildList {
                        while (cursor.moveToNext()) {
                            add(cursor.columnNames.mapIndexed { index, name ->
                                name to if (cursor.isNull(index)) null else cursor.getString(index)
                            }.toMap())
                        }
                    }
                }

            override fun close() = db.close()
        })
    }
}
