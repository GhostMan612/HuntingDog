// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.data.atlas

import android.content.Context
import android.util.AtomicFile
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import net.zetetic.database.sqlcipher.SQLiteDatabase

object AndroidAtlas {
    private val installLock = Any()
    private val sqliteHeader = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)

    fun open(context: Context): AtlasRepository {
        System.loadLibrary("sqlcipher")
        val file = install(context.noBackupFilesDir) {
            context.assets.open("db/atlas_ref_seed.db")
        }
        val db = SQLiteDatabase.openDatabase(
            file.path, null, SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS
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

    internal fun install(directory: File, openSeed: () -> InputStream): File = synchronized(installLock) {
        // Reference packs are replaceable; never place user data here.
        val file = AtomicFile(File(directory, "atlas_ref.db"))
        val stamp = AtomicFile(File(directory, "atlas_ref.db.stamp"))
        val expectedStamp = openSeed().use { input ->
            val digest = MessageDigest.getInstance("SHA-256")
            DigestInputStream(input, digest).use { stream ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (stream.read(buffer) != -1) { }
            }
            digest.digest().toHex()
        }
        val current = try {
            file.baseFile.isFile && file.openRead().use(::hasSqliteHeader) &&
                stamp.openRead().use { it.readBytes().toString(Charsets.US_ASCII) } == expectedStamp
        } catch (_: IOException) {
            false
        }
        if (current) return@synchronized file.baseFile

        val output = file.startWrite()
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            openSeed().use { seed ->
                val input = DigestInputStream(seed, digest).buffered()
                input.mark(sqliteHeader.size)
                check(hasSqliteHeader(input)) { "Invalid SQLite atlas header" }
                input.reset()
                input.copyTo(output)
            }
            check(digest.digest().toHex() == expectedStamp) { "Atlas seed changed during installation" }
            file.finishWrite(output)
        } catch (failure: Exception) {
            file.failWrite(output)
            throw failure
        }

        val stampOutput = stamp.startWrite()
        try {
            stampOutput.write(expectedStamp.toByteArray(Charsets.US_ASCII))
            stamp.finishWrite(stampOutput)
        } catch (failure: Exception) {
            stamp.failWrite(stampOutput)
            throw failure
        }
        file.baseFile
    }

    private fun hasSqliteHeader(input: InputStream): Boolean = try {
        val header = ByteArray(sqliteHeader.size)
        DataInputStream(input).readFully(header)
        header.contentEquals(sqliteHeader)
    } catch (_: EOFException) {
        false
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
