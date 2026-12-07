package dev.keycorrect.core.data

import androidx.sqlite.db.SupportSQLiteDatabase
import dev.keycorrect.core.learning.model.JournalEntry
import dev.keycorrect.core.learning.model.LearningJson
import dev.keycorrect.core.learning.model.LearningStore
import dev.keycorrect.core.learning.model.PersistedLearning
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * [LearningStore] on the encrypted [KeyCorrectDatabase] (schema v7): the whole [PersistedLearning]
 * is one serialized row of `learning_state` ([LearningJson]), the journal one row per update.
 * [commit] (state + new journal entries + trim) and [replaceAll] (state + whole journal, used by
 * the forget operations) are each one transaction, so a crash can never leave state and journal out
 * of step, nor a half-written state. Sentence-buffer text lives only in this SQLCipher database and
 * is removed by [clear]. [clear] never touches `user_words` or `shortcuts`.
 *
 * All work runs on the dispatcher injected into [KeyCorrectDatabase]. Calls are serialised so a
 * [load] never observes a half-finished [commit].
 */
class SqlLearningStore(private val database: KeyCorrectDatabase) : LearningStore {
    private val lock = Mutex()

    override suspend fun load(): PersistedLearning? = lock.withLock {
        database.read { db -> readBlob(db)?.let(LearningJson::decodeState) }
    }

    override suspend fun commit(
        state: PersistedLearning,
        entries: List<JournalEntry>,
        truncateBefore: Long,
    ) {
        lock.withLock {
            database.transaction { db ->
                writeState(db, state)
                insertJournal(db, entries)
                deleteJournalBefore(db, truncateBefore)
            }
        }
    }

    override suspend fun replaceAll(state: PersistedLearning, journal: List<JournalEntry>) {
        lock.withLock { database.transaction { db -> replaceAllIn(db, state, journal) } }
    }

    /**
     * Writes [state] and replaces the whole journal inside a transaction the caller owns (backup
     * restore, which changes other tables in the same transaction). Callers hold [withWriteLock].
     */
    internal fun replaceAllIn(
        db: SupportSQLiteDatabase,
        state: PersistedLearning,
        journal: List<JournalEntry>,
    ) {
        writeState(db, state)
        deleteJournalBefore(db, Long.MAX_VALUE)
        insertJournal(db, journal)
    }

    internal suspend fun <T> withWriteLock(block: suspend () -> T): T = lock.withLock { block() }

    private fun writeState(db: SupportSQLiteDatabase, state: PersistedLearning) {
        db.compileStatement("INSERT OR REPLACE INTO learning_state (id, payload) VALUES (0, ?)")
            .use { st ->
                st.bindBlob(1, LearningJson.encodeState(state))
                st.executeInsert()
            }
    }

    /**
     * The payload in [BLOB_CHUNK]-byte slices: a cursor window is about 2 MB, a state can be
     * larger.
     */
    private fun readBlob(db: SupportSQLiteDatabase): ByteArray? {
        val size =
            db.query("SELECT length(payload) FROM learning_state WHERE id = 0").use { c ->
                if (c.moveToFirst()) c.getInt(0) else return null
            }
        val out = ByteArrayOutputStream(size)
        var from = 1 // substr is 1-based
        while (from <= size) {
            db.query(
                    "SELECT substr(payload, ?, ?) FROM learning_state WHERE id = 0",
                    arrayOf<Any?>(from, BLOB_CHUNK),
                )
                .use { c -> if (c.moveToFirst()) out.write(c.getBlob(0)) }
            from += BLOB_CHUNK
        }
        return out.toByteArray()
    }

    private fun insertJournal(db: SupportSQLiteDatabase, entries: List<JournalEntry>) {
        if (entries.isEmpty()) return
        db.compileStatement("INSERT INTO learning_journal (time_millis, payload) VALUES (?, ?)")
            .use { st ->
                for (e in entries) {
                    st.bindLong(1, e.timeMillis)
                    st.bindString(2, LearningJson.encodeUpdate(e.update))
                    st.executeInsert()
                }
            }
    }

    private fun deleteJournalBefore(db: SupportSQLiteDatabase, timeMillis: Long) {
        db.compileStatement("DELETE FROM learning_journal WHERE time_millis < ?").use { st ->
            st.bindLong(1, timeMillis)
            st.executeUpdateDelete()
        }
    }

    override suspend fun journalSince(timeMillis: Long): List<JournalEntry> = lock.withLock {
        database.read { db ->
            db.query(
                    "SELECT time_millis, payload FROM learning_journal WHERE time_millis >= ? " +
                        "ORDER BY time_millis, rowid",
                    arrayOf<Any?>(timeMillis),
                )
                .use { c ->
                    buildList {
                        while (c.moveToNext()) {
                            // Undecodable (newer/corrupt) payloads are skipped, never fatal.
                            val update = LearningJson.decodeUpdate(c.getString(1)) ?: continue
                            add(JournalEntry(c.getLong(0), update))
                        }
                    }
                }
        }
    }

    override suspend fun clear() {
        lock.withLock {
            database.transaction { db ->
                Schema.LEARNING_TABLES.forEach { db.execSQL("DELETE FROM $it") }
            }
        }
    }

    private companion object {
        const val BLOB_CHUNK = 512 * 1024
    }
}
