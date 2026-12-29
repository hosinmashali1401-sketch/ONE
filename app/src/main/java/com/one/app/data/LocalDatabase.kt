package com.one.app.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.one.domain.ChatMessage
import com.one.domain.ChatRole

class LocalDatabase(context: Context) : SQLiteOpenHelper(
    context,
    DATABASE_NAME,
    null,
    DATABASE_VERSION,
) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE $TABLE_MESSAGES (
                id TEXT PRIMARY KEY NOT NULL,
                role TEXT NOT NULL,
                content TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 1) onCreate(db)
    }

    fun readMessages(): List<ChatMessage> {
        val messages = mutableListOf<ChatMessage>()
        readableDatabase.query(
            TABLE_MESSAGES,
            arrayOf(COLUMN_ID, COLUMN_ROLE, COLUMN_CONTENT, COLUMN_CREATED_AT),
            null,
            null,
            null,
            null,
            "$COLUMN_CREATED_AT ASC, rowid ASC",
        ).use { cursor ->
            while (cursor.moveToNext()) {
                messages += ChatMessage(
                    id = cursor.getString(0),
                    role = ChatRole.valueOf(cursor.getString(1)),
                    content = cursor.getString(2),
                    createdAtMillis = cursor.getLong(3),
                )
            }
        }
        return messages
    }

    fun insertMessage(message: ChatMessage) {
        val values = android.content.ContentValues().apply {
            put(COLUMN_ID, message.id)
            put(COLUMN_ROLE, message.role.name)
            put(COLUMN_CONTENT, message.content)
            put(COLUMN_CREATED_AT, message.createdAtMillis)
        }
        writableDatabase.insertOrThrow(TABLE_MESSAGES, null, values)
    }

    fun deleteMessages() {
        writableDatabase.delete(TABLE_MESSAGES, null, null)
    }

    private companion object {
        const val DATABASE_NAME = "one-chat.db"
        const val DATABASE_VERSION = 1
        const val TABLE_MESSAGES = "messages"
        const val COLUMN_ID = "id"
        const val COLUMN_ROLE = "role"
        const val COLUMN_CONTENT = "content"
        const val COLUMN_CREATED_AT = "created_at"
    }
}
