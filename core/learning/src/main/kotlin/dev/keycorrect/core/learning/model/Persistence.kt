package dev.keycorrect.core.learning.model

import dev.keycorrect.core.learning.LearningUpdate
import kotlinx.serialization.Serializable

/*
 * Persistence boundary of the personal models (docs/PLAN.md §6.4). Everything is plain serializable
 * rows of primitives and strings: the database stores the whole [PersistedLearning] as one
 * serialized value, the backup holds the same rows. The store encrypts; the model never touches I/O.
 */

/** One n-gram: [order] 1..3, [key] = words joined by a single space (already normalised). */
@Serializable
data class NgramRow(
    val order: Int,
    val key: String,
    val weight: Double,
    /** Active-clock millis at which [weight] was valid. */
    val lastActiveMillis: Long = 0,
)

/** Correction memory cell; [bucket] "" is the bucket-free (global) cell. */
@Serializable
data class CorrectionRow(
    val typed: String,
    val target: String,
    val bucket: String = "",
    val score: Double,
    val lastActiveMillis: Long = 0,
)

/** Built-in tune cell: [score] of the word [word] after [prev] (normalised keys). */
@Serializable
data class TuneRow(
    val prev: String,
    val word: String,
    val score: Double,
    val lastActiveMillis: Long = 0,
)

@Serializable
data class SuppressionRow(val typed: String, val target: String, val createdAtMillis: Long = 0)

@Serializable data class BlockRow(val word: String, val createdAtMillis: Long = 0)

/**
 * A user dictionary word. [reason] = ordinal of [LearningUpdate.AddUserWord.Reason]. [removed] rows
 * are tombstones (the user removed the word; it is never auto-promoted again).
 */
@Serializable
data class UserWordRow(
    val key: String,
    val word: String,
    val reason: Int = 0,
    val createdAtMillis: Long = 0,
    val removed: Boolean = false,
    /** The app's store already had the word when the model added it (see Lexicon.UserWord). */
    val preExisting: Boolean = false,
)

@Serializable
data class CandidateWordRow(
    val key: String,
    val word: String,
    val commitWeight: Double,
    val firstSeenMillis: Long = 0,
    val lastSeenMillis: Long = 0,
)

@Serializable
data class CandidateSessionRow(val key: String, val sessionId: Long, val weight: Double)

@Serializable data class CasingRow(val key: String, val surface: String, val count: Double)

/** Touch statistics of one key: decayed weighted sums (mean = sumX / weight). */
@Serializable
data class TouchRow(
    val touchKey: String,
    /** Key character as a UTF-16 code. */
    val char: Int,
    /** Raw (undecayed) sample count, used for the evidence threshold. */
    val samples: Int,
    val weight: Double,
    val sumX: Double,
    val sumY: Double,
    val sumXX: Double,
    val sumYY: Double,
    val lastActiveMillis: Long,
)

@Serializable data class TouchProfileRow(val touchKey: String, val words: Int)

/** Ranker weight [index]; [checkpointMillis] = -1 for the live weights, else a checkpoint time. */
@Serializable
data class RankerWeightRow(val checkpointMillis: Long, val index: Int, val value: Double)

/**
 * [kind] 0 = autocorrect outcome (a = 1 reverted / 0 kept), 1 = phrase feedback (a offered, b
 * accepted).
 */
@Serializable data class OutcomeRow(val kind: Int, val timeMillis: Long, val a: Int, val b: Int = 0)

@Serializable
data class SentenceRow(val sessionId: Long = 0, val text: String, val timeMillis: Long)

/**
 * Keeps of a reverted autocorrection (rows 6/7). [corrected] "" = the count for the typed word over
 * every correction of it; otherwise the count for that (typed, corrected) pair. [typed] and
 * [corrected] are surface forms (apostrophes folded); lookups normalise them.
 */
@Serializable
data class KeepRow(
    val typed: String,
    val corrected: String = "",
    val count: Int,
    val firstMillis: Long = 0,
    val lastMillis: Long = 0,
)

/** A user-dictionary add the app has not yet confirmed to have stored. */
@Serializable data class PendingAddRow(val word: String, val reason: Int)

/** Complete model state as rows. Lists are sorted so equal states compare equal. */
@Serializable
data class PersistedLearning(
    val formatVersion: Int = FORMAT_VERSION,
    val activeClockMillis: Long = 0,
    val lastWallMillis: Long = Long.MIN_VALUE,
    val rankerUpdates: Long = 0,
    val lastCheckpointMillis: Long = Long.MIN_VALUE,
    val ngrams: List<NgramRow> = emptyList(),
    val corrections: List<CorrectionRow> = emptyList(),
    val suppressions: List<SuppressionRow> = emptyList(),
    val blocks: List<BlockRow> = emptyList(),
    val userWords: List<UserWordRow> = emptyList(),
    val candidates: List<CandidateWordRow> = emptyList(),
    val candidateSessions: List<CandidateSessionRow> = emptyList(),
    val casing: List<CasingRow> = emptyList(),
    val touch: List<TouchRow> = emptyList(),
    val touchProfiles: List<TouchProfileRow> = emptyList(),
    val rankerWeights: List<RankerWeightRow> = emptyList(),
    val outcomes: List<OutcomeRow> = emptyList(),
    val sentences: List<SentenceRow> = emptyList(),
    val pendingAdds: List<PendingAddRow> = emptyList(),
    /** Added in format 2; absent (empty) in older states. */
    val keeps: List<KeepRow> = emptyList(),
    /** Added in format 3 (built-in tune overlay); empty in older states. */
    val tune: List<TuneRow> = emptyList(),
    /** Added in format 3: lifetime counters for the LLM-tuning readiness note. */
    val wordsLearned: Long = 0,
    val contextCorrections: Long = 0,
) {
    companion object {
        /**
         * 2: [keeps]. 3: [tune], [wordsLearned], [contextCorrections]. Older states load unchanged
         * with the new parts empty.
         */
        const val FORMAT_VERSION = 3
    }
}

/** A journaled (additive) update, kept 24 h so "forget since T" can subtract it. */
data class JournalEntry(val timeMillis: Long, val update: LearningUpdate)

/**
 * Where learning lives between runs. Implemented by an encrypted store in the app and by
 * [InMemoryLearningStore] in tests. The state and the journal payloads are serialized by
 * [LearningJson].
 */
interface LearningStore {
    suspend fun load(): PersistedLearning?

    /**
     * Saves [state], appends [entries] to the journal and deletes journal entries older than
     * [truncateBefore], atomically (SQL: one transaction), so a crash never leaves state and
     * journal out of step. Pass `Long.MIN_VALUE` to keep the whole journal.
     */
    suspend fun commit(
        state: PersistedLearning,
        entries: List<JournalEntry>,
        truncateBefore: Long,
    )

    /**
     * Replaces the state AND the whole journal with [state] / [journal] atomically (forget
     * operations rewrite both, and a crash must not leave one half done).
     */
    suspend fun replaceAll(state: PersistedLearning, journal: List<JournalEntry>)

    /** Entries with `timeMillis >= timeMillis`, oldest first. */
    suspend fun journalSince(timeMillis: Long): List<JournalEntry>

    /** Delete everything (state and journal). */
    suspend fun clear()
}

class InMemoryLearningStore : LearningStore {
    var state: PersistedLearning? = null
        private set

    private val journal = ArrayList<JournalEntry>()

    override suspend fun load(): PersistedLearning? = state

    override suspend fun journalSince(timeMillis: Long): List<JournalEntry> =
        synchronized(journal) { journal.filter { it.timeMillis >= timeMillis } }

    override suspend fun commit(
        state: PersistedLearning,
        entries: List<JournalEntry>,
        truncateBefore: Long,
    ) {
        synchronized(journal) {
            this.state = state
            journal.addAll(entries)
            journal.removeAll { it.timeMillis < truncateBefore }
        }
    }

    override suspend fun replaceAll(state: PersistedLearning, journal: List<JournalEntry>) {
        synchronized(this.journal) {
            this.state = state
            this.journal.clear()
            this.journal.addAll(journal)
        }
    }

    override suspend fun clear() {
        state = null
        synchronized(journal) { journal.clear() }
    }

    internal fun journalSize(): Int = synchronized(journal) { journal.size }
}
