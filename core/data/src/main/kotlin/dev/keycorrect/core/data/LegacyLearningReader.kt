package dev.keycorrect.core.data

import android.database.Cursor
import androidx.sqlite.db.SupportSQLiteDatabase
import dev.keycorrect.core.learning.model.BlockRow
import dev.keycorrect.core.learning.model.CandidateSessionRow
import dev.keycorrect.core.learning.model.CandidateWordRow
import dev.keycorrect.core.learning.model.CasingRow
import dev.keycorrect.core.learning.model.CorrectionRow
import dev.keycorrect.core.learning.model.KeepRow
import dev.keycorrect.core.learning.model.NgramRow
import dev.keycorrect.core.learning.model.OutcomeRow
import dev.keycorrect.core.learning.model.PendingAddRow
import dev.keycorrect.core.learning.model.PersistedLearning
import dev.keycorrect.core.learning.model.RankerWeightRow
import dev.keycorrect.core.learning.model.SentenceRow
import dev.keycorrect.core.learning.model.SuppressionRow
import dev.keycorrect.core.learning.model.TouchProfileRow
import dev.keycorrect.core.learning.model.TouchRow
import dev.keycorrect.core.learning.model.TuneRow
import dev.keycorrect.core.learning.model.UserWordRow

/**
 * Reads the learning state from the tables of schema v2-v6, one table per list. Used once, by
 * [Schema.migrateV6ToV7]; the state lives in one row from v7 on.
 */
@Suppress("LongMethod", "MagicNumber") // Frozen column lists of the v2-v6 tables, read once.
internal object LegacyLearningReader {
    fun readState(db: SupportSQLiteDatabase): PersistedLearning? {
        val meta = HashMap<String, String>()
        db.query("SELECT key, value FROM learning_meta").use { c ->
            while (c.moveToNext()) meta[c.getString(0)] = c.getString(1)
        }
        if (META_FORMAT_VERSION !in meta) return null // never saved
        val d = PersistedLearning()
        return PersistedLearning(
            formatVersion = meta.getValue(META_FORMAT_VERSION).toInt(),
            activeClockMillis = meta[META_ACTIVE_CLOCK]?.toLong() ?: d.activeClockMillis,
            lastWallMillis = meta[META_LAST_WALL]?.toLong() ?: d.lastWallMillis,
            rankerUpdates = meta[META_RANKER_UPDATES]?.toLong() ?: d.rankerUpdates,
            lastCheckpointMillis = meta[META_LAST_CHECKPOINT]?.toLong() ?: d.lastCheckpointMillis,
            wordsLearned = meta[META_WORDS_LEARNED]?.toLong() ?: d.wordsLearned,
            contextCorrections = meta[META_CONTEXT_CORRECTIONS]?.toLong() ?: d.contextCorrections,
            tune =
                db.readAll("SELECT prev, word, score, last_active FROM learning_tune") {
                    TuneRow(it.getString(0), it.getString(1), it.getDouble(2), it.getLong(3))
                },
            ngrams =
                db.readAll("SELECT ord, key, weight, last_active FROM learning_ngrams") {
                    NgramRow(it.getInt(0), it.getString(1), it.getDouble(2), it.getLong(3))
                },
            corrections =
                db.readAll(
                    "SELECT typed, target, bucket, score, last_active FROM learning_corrections"
                ) {
                    CorrectionRow(
                        it.getString(0),
                        it.getString(1),
                        it.getString(2),
                        it.getDouble(3),
                        it.getLong(4),
                    )
                },
            suppressions =
                db.readAll("SELECT typed, target, created_at FROM learning_suppressions") {
                    SuppressionRow(it.getString(0), it.getString(1), it.getLong(2))
                },
            blocks =
                db.readAll("SELECT word, created_at FROM learning_blocks") {
                    BlockRow(it.getString(0), it.getLong(1))
                },
            userWords =
                db.readAll(
                    "SELECT key, word, reason, created_at, removed FROM learning_user_words"
                ) {
                    UserWordRow(
                        it.getString(0),
                        it.getString(1),
                        it.getInt(2),
                        it.getLong(3),
                        it.getInt(4) and 1 != 0,
                        it.getInt(4) and 2 != 0,
                    )
                },
            candidates =
                db.readAll(
                    "SELECT key, word, commit_weight, first_seen, last_seen FROM learning_candidates"
                ) {
                    CandidateWordRow(
                        it.getString(0),
                        it.getString(1),
                        it.getDouble(2),
                        it.getLong(3),
                        it.getLong(4),
                    )
                },
            candidateSessions =
                db.readAll("SELECT key, session_id, weight FROM learning_candidate_sessions") {
                    CandidateSessionRow(it.getString(0), it.getLong(1), it.getDouble(2))
                },
            keeps =
                db.readAll(
                    "SELECT typed, corrected, count, first_millis, last_millis FROM learning_keeps"
                ) {
                    KeepRow(
                        it.getString(0),
                        it.getString(1),
                        it.getInt(2),
                        it.getLong(3),
                        it.getLong(4),
                    )
                },
            casing =
                db.readAll("SELECT key, surface, count FROM learning_casing") {
                    CasingRow(it.getString(0), it.getString(1), it.getDouble(2))
                },
            touch =
                db.readAll(
                    "SELECT touch_key, char_code, samples, weight, sum_x, sum_y, sum_xx, sum_yy, " +
                        "last_active FROM learning_touch"
                ) {
                    TouchRow(
                        it.getString(0),
                        it.getInt(1),
                        it.getInt(2),
                        it.getDouble(3),
                        it.getDouble(4),
                        it.getDouble(5),
                        it.getDouble(6),
                        it.getDouble(7),
                        it.getLong(8),
                    )
                },
            touchProfiles =
                db.readAll("SELECT touch_key, words FROM learning_touch_profiles") {
                    TouchProfileRow(it.getString(0), it.getInt(1))
                },
            rankerWeights =
                db.readAll("SELECT checkpoint_millis, idx, value FROM learning_ranker_weights") {
                    RankerWeightRow(it.getLong(0), it.getInt(1), it.getDouble(2))
                },
            outcomes =
                db.readAll("SELECT kind, time_millis, a, b FROM learning_outcomes") {
                    OutcomeRow(it.getInt(0), it.getLong(1), it.getInt(2), it.getInt(3))
                },
            sentences =
                db.readAll("SELECT session_id, text, time_millis FROM learning_sentences") {
                    SentenceRow(it.getLong(0), it.getString(1), it.getLong(2))
                },
            pendingAdds =
                db.readAll("SELECT word, reason FROM learning_pending_adds") {
                    PendingAddRow(it.getString(0), it.getInt(1))
                },
        )
    }

    /**
     * Reads `SELECT cols FROM table` in saved list order (rowid), [PAGE] rows per query. Paging by
     * rowid matters: a single cursor over 100k+ rows re-steps from the start on every cursor-window
     * refill, which made a 120k-row table take seconds instead of tens of milliseconds.
     */
    private inline fun <T> SupportSQLiteDatabase.readAll(
        sql: String,
        map: (Cursor) -> T,
    ): List<T> {
        val columns = sql.substringBefore(" FROM ")
        val table = sql.substringAfter(" FROM ")
        val page = "$columns, rowid FROM $table WHERE rowid > ? ORDER BY rowid LIMIT $PAGE"
        val out = ArrayList<T>()
        var after = Long.MIN_VALUE
        while (true) {
            var n = 0
            query(page, arrayOf<Any?>(after)).use { c ->
                val rowid = c.columnCount - 1
                while (c.moveToNext()) {
                    out.add(map(c))
                    after = c.getLong(rowid)
                    n++
                }
            }
            if (n < PAGE) return out
        }
    }

    private const val PAGE = 4096
    private const val META_FORMAT_VERSION = "format_version"
    private const val META_ACTIVE_CLOCK = "active_clock_millis"
    private const val META_LAST_WALL = "last_wall_millis"
    private const val META_RANKER_UPDATES = "ranker_updates"
    private const val META_LAST_CHECKPOINT = "last_checkpoint_millis"
    private const val META_WORDS_LEARNED = "words_learned"
    private const val META_CONTEXT_CORRECTIONS = "context_corrections"
}
