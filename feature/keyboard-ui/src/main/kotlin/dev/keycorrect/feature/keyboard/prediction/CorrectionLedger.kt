package dev.keycorrect.feature.keyboard.prediction

import dev.keycorrect.core.learning.AutocorrectReverted
import dev.keycorrect.core.learning.RevertKind
import dev.keycorrect.core.learning.SentenceContext
import dev.keycorrect.core.learning.WordCommitted
import dev.keycorrect.core.learning.WordReplaced
import java.nio.CharBuffer

/** The undo window after an autocorrection: what backspace restores. */
internal class Undo(
    val typed: String,
    val applied: String,
    val separator: String,
    /** The autocorrection that was applied. */
    val correction: Correction?,
)

/** What reverting an autocorrection with the next backspace reports. */
internal class Correction(
    val tracked: Tracked?,
    /** The "kept" event, emitted once the undo window closes without a backspace. */
    var pendingKept: WordCommitted?,
    /**
     * The corrected word for the sentence buffer, recorded only once the undo window closes (an
     * undone correction must not leave the corrected word in the buffer next to the restored one);
     * see [CorrectionLedger.keep]. Dropped by an undo.
     */
    var pendingWord: String? = null,
    var pendingWordEnd: Boolean = false,
)

/** How a re-composed word ended, see [CorrectionLedger.settle]. */
internal enum class Resolution {
    None,
    Unchanged,
    Reported,

    /** An autocorrection's typed word is back and held; the caller adds no new word for it. */
    Deferred,
}

/**
 * Everything that follows an autocorrection after it was applied, so that [PredictiveInput] only
 * reports what happened to a word (finished, undone, typed on, moved away from, field left):
 * - the *undo window* ([openUndo], [closeUndo], [takeUndo]) and the "kept" event it holds;
 * - the *word memory* of recent words, which a later edit is recognised from;
 * - the *edit session* on a word that was re-composed ([beginEdit], [endEdit], [settle]);
 * - the *held revert*: an undone (or deleted and retyped) correction is reported only once the
 *   restored word is finished ([hold], [flushHeld], [dropHeld]);
 * - the *retype guard* and the words the user kept as typed, which stop the same correction from
 *   being applied again.
 *
 * Nothing is kept while the learning gate is closed ([wipe]), except the retype guard and the kept
 * words, which also work where learning is off. Main thread only.
 */
@Suppress("TooManyFunctions") // one lifecycle over shared state; splitting would split its fields
internal class CorrectionLedger(
    private val learn: LearningRecorder,
    private val cache: TextContextCache,
    /** Whether a word is being composed. */
    private val composing: () -> Boolean,
) {
    private val memory = WordMemory()
    private var undo: Undo? = null
    private var edit: EditSession? = null
    private var held: Tracked? = null

    /** Words kept as typed by tapping the literal chip; not auto-corrected again this session. */
    private val reverted = ArrayDeque<String>()

    /**
     * The (lower-cased) word whose autocorrection was just taken back: while the user puts it back
     * it isn't corrected again. Lives only until they move on, so it is no lasting rule. Kept even
     * where learning is off.
     */
    private var retypeGuard: String? = null

    // ---------------------------------------------------------------- what stops a correction

    /** The user has explicitly said to keep [word] as typed, or is putting it back. */
    fun keepsAsTyped(word: String): Boolean = wasKeptLiteral(word) || isPuttingBack(word)

    /** [word] was put back after its autocorrection was taken back: not corrected this time. */
    fun isPuttingBack(word: String): Boolean {
        val editing = edit?.tracked
        return (editing != null && editing.autocorrected && sameWord(word, editing.typed)) ||
            retypeGuard?.let { sameWord(it, word) } == true ||
            // The corrected word was deleted and this is the word they typed originally.
            deletedCorrection(word) != null
    }

    fun keepLiteral(typed: String) {
        reverted.addLast(typed.lowercase())
        while (reverted.size > MAX_REVERTED) reverted.removeFirst()
    }

    /** Whether the user kept [word] as typed by tapping the literal chip. */
    fun wasKeptLiteral(word: String): Boolean = word.lowercase() in reverted

    // ---------------------------------------------------------------- the guard

    /** The user moved on from the restored word, however it was settled. */
    fun moveOn() {
        retypeGuard = null
    }

    /** The word is settled, unless a held revert still follows the restored word. */
    fun moveOnUnlessHeld() {
        if (held == null) retypeGuard = null
    }

    /** The composing word was deleted down to nothing. */
    fun wordDeleted() {
        edit?.deleted = true
        moveOnUnlessHeld()
    }

    // ---------------------------------------------------------------- the undo window

    fun openUndo(u: Undo?) {
        undo = u
    }

    /** The undo window's content for a backspace to use; the window is closed. */
    fun takeUndo(): Undo? = undo.also { undo = null }

    /** The undo window closed without a backspace: the autocorrection stood. */
    fun closeUndo() {
        val u = takeUndo() ?: return
        keep(u.correction)
    }

    fun keep(c: Correction?) {
        if (c == null) return
        c.pendingWord?.let { learn.sentenceWord(it, c.pendingWordEnd) }
        c.pendingWord = null
        val event = c.pendingKept ?: return
        c.pendingKept = null
        learn.emit(event)
    }

    /**
     * One backspace took the correction of [u] back (rows 6, 7, 22) and its typed word is in the
     * text again, as the composing word or, after [deliberateSeparator], as committed text. Nothing
     * is reported yet: the user may be undoing a wrong fix in order to type the word they meant.
     * The revert is held until the restored word is finished (see [settle]); after a deliberate
     * separator it is finished already, a keep.
     */
    fun undone(u: Undo, deliberateSeparator: Boolean) {
        edit = null
        val c = u.correction
        if (c != null) {
            c.pendingWord = null // the corrected word is not recorded
            c.pendingKept = null
            val t = c.tracked
            if (t != null && learn.open) hold(t, RevertKind.ImmediateBackspace)
        }
        if (deliberateSeparator) {
            flushHeld() // finished as typed, punctuation already there: a keep
        } else {
            val tracked = c?.tracked
            if (learn.open && tracked != null && held === tracked) {
                edit = EditSession(u.typed, tracked)
            }
        }
        // Still no auto-correction if the user backspaces the punctuation and finishes again; set
        // after the hold, as holding another revert clears it.
        retypeGuard = u.typed.lowercase()
    }

    // ---------------------------------------------------------------- the held revert

    /**
     * Holds the revert of [t], whose restored word [Tracked.typed] is in the text, until it is
     * finished. Settled by [settle] (edited or swapped), [flushHeld] (the user moved on, so it was
     * kept) or [dropHeld] (abandoned: nothing is reported).
     */
    private fun hold(t: Tracked, kind: RevertKind) {
        if (held != null && held !== t) flushHeld()
        t.undone = kind
        held = t
        retypeGuard = t.typed.lowercase()
    }

    /** The user typed on without touching the restored word: it stands, so the revert is a keep. */
    fun flushHeld() {
        retypeGuard = null
        val t = held ?: return
        held = null
        val kind = t.undone
        t.undone = null
        forgetTracked(t)
        if (kind == null || !learn.open) return
        learn.emit(
            AutocorrectReverted(
                learn.stamp(),
                learn.profile,
                t.context,
                t.typed,
                t.committed,
                kind,
                t.typed,
            )
        )
    }

    /**
     * The restored word was abandoned (deleted entirely, or the field or cursor changed before it
     * was finished): there is no evidence either way, so nothing is reported.
     */
    fun dropHeld() {
        retypeGuard = null
        val t = held ?: return
        held = null
        t.undone = null
        forgetTracked(t)
    }

    private fun forgetTracked(t: Tracked) {
        memory.remove(t)
        if (edit?.tracked === t) edit?.tracked = null
    }

    /** A key was typed: if no restored word is being edited, it was left alone and stands. */
    fun settleHeld() {
        if (edit == null && !composing()) flushHeld()
    }

    // ---------------------------------------------------------------- edit sessions

    /**
     * The word [word] before the cursor was re-composed for editing. A revert held for another word
     * is dropped when [dropsOtherHeld].
     */
    fun beginEdit(word: String, dropsOtherHeld: Boolean = true) {
        edit = null
        if (!learn.open) return
        val found = memory.find(word, SentenceContext.lastWords(cache.before), learn.now())
        if (dropsOtherHeld && held != null && held !== found) dropHeld()
        edit = EditSession(word, found)
    }

    /** The edit was abandoned (the user moved on without finishing the word). */
    fun endEdit() {
        val e = edit ?: return
        edit = null
        val t = held
        if (t != null && e.tracked === t) dropHeld()
    }

    /** A swiped word in the text was deleted: it never happened, so it is forgotten. */
    fun forget(word: String) {
        if (!learn.open) return
        memory.find(word, SentenceContext.lastWords(cache.before), learn.now())?.let(memory::remove)
    }

    // ---------------------------------------------------------------- finished words

    /** A word was finished: it is remembered for the edits that may follow. */
    fun remember(t: Tracked) = memory.add(t)

    fun clearMemory() = memory.clear()

    /** A new field: the words reverted and remembered in the last one say nothing here. */
    fun newField() {
        reverted.clear()
        memory.clear()
    }

    /** The learning gate closed: nothing of it is kept. */
    fun wipe() {
        memory.clear()
        edit = null
        held = null
        undo?.correction?.pendingKept = null
        undo?.correction?.pendingWord = null
    }

    /** Everything left open is closed against the current gate. */
    fun settleAll() {
        closeUndo()
        endEdit()
        dropHeld() // the field changed before the restored word was finished
    }

    /** The word state was reset: the undo window and edit end, the guard goes. */
    fun reset() {
        retypeGuard = null
        closeUndo()
        endEdit()
    }

    /**
     * The autocorrection whose corrected word the word now being written ([context] before it)
     * replaces, if the word stands where it stood by what the text says: [deletedCorrection]. Not
     * looked for while a word with a remembered correction is being edited.
     */
    fun replacedCorrection(context: List<String>): Tracked? =
        if (edit?.tracked == null) deletedCorrection(null, context) else null

    /**
     * The remembered autocorrection T→C whose corrected word C was deleted from the text, so that
     * the word now being written ([typed], or any word when null) stands where C stood, whether or
     * not the deletion went through a re-composed word. Found by what the text says, not by an
     * [EditSession]: a session ends at any unrelated edit or cursor report, while the deletion of a
     * word the user wrote a moment ago can take many keystrokes (and characters typed after the
     * word and deleted again). Needs the same evidence as everything else here, checked against the
     * editor's text: the word is still inside the tracking window, the words before the one being
     * written are the words that were before C ([context]), and C no longer stands after them
     * anywhere in the text around the cursor. Null when that can't be verified.
     */
    private fun deletedCorrection(typed: String?, context: List<String>? = null): Tracked? {
        if (!learn.open || typed != null && typed.isEmpty()) return null
        if (!cache.beforeReadable || !cache.afterKnown) return null
        if (memory.size == 0) return null
        return memory
            .autocorrections(
                { context ?: SentenceContext.lastWords(cache.before) },
                typed,
                learn.now(),
            )
            .firstOrNull { !standsInText(it) }
    }

    /** Whether the corrected word of [t] still stands after its context in the cached text. */
    private fun standsInText(t: Tracked): Boolean {
        val text =
            if (cache.after.isEmpty()) cache.before.toString() else "${cache.before} ${cache.after}"
        val word = t.committed
        var from = 0
        while (true) {
            val i = text.indexOf(word, from, ignoreCase = true)
            if (i < 0) return false
            val end = i + word.length
            val bounded =
                (i == 0 || !isWordChar(text[i - 1])) &&
                    (end == text.length || !isWordChar(text[end]))
            // A view, not a copy: this runs for every match of a common word like "the".
            if (bounded && SentenceContext.lastWords(CharBuffer.wrap(text, 0, i)) == t.context) {
                return true
            }
            from = i + 1
        }
    }

    private fun isWordChar(c: Char) = c.isLetterOrDigit() || isApostrophe(c)

    /**
     * Settles the word [x] a re-composed word ended as (and the session that explains it: the one
     * being edited, or, for a word written where [replaced], a deleted corrected word stood, one
     * made from the memory of that correction). The edit session ends.
     */
    fun settle(replaced: Tracked?, x: String, viaPick: Boolean): Resolution {
        val current = edit
        val session =
            if (current?.tracked != null || replaced == null) current
            else EditSession(replaced.committed, replaced).also { it.deleted = true }
        edit = null
        return resolveEdit(session, x, viaPick)
    }

    /**
     * A re-composed word ended as [x]. If it was a remembered word, says what happened to it: an
     * autocorrection put back, edited or swapped for a suggestion; or any other word replaced.
     *
     * An undone or deleted-and-retyped autocorrection of T into C is classified by how the restored
     * word ends, not by the undo itself:
     * - finished as T again: nothing yet, it is [Resolution.Deferred] (a keep once the user moves
     *   on, see [flushHeld]; an edit of it later is judged here again);
     * - finished as an X ≠ T related to T or C: `EditedLater` with X (the user meant X; no keep),
     *   or `SwitchedToSuggestion` if X came from a suggestion tap;
     * - finished as C, or as an unrelated word: nothing is reported (a rewording, not a verdict on
     *   the correction);
     * - abandoned or left with the field: [dropHeld], nothing is reported.
     */
    private fun resolveEdit(s: EditSession?, x: String, viaPick: Boolean): Resolution {
        if (s == null) return Resolution.None
        val t = s.tracked
        if (t == null) {
            return if (sameWord(x, s.original)) Resolution.Unchanged else Resolution.None
        }
        val kindHeld = t.undone
        if (held === t) held = null
        t.undone = null
        // A held revert waits for the user, not for the clock.
        if (kindHeld == null && !memory.isFresh(t, learn.now())) {
            memory.remove(t)
            return if (sameWord(x, s.original)) Resolution.Unchanged else Resolution.None
        }
        if (kindHeld == null && sameWord(x, t.committed)) return Resolution.Unchanged
        val profile = learn.profile
        if (t.autocorrected) {
            if (!sameWord(x, t.committed) && sameWord(x, t.typed)) {
                val kind =
                    when {
                        s.deleted -> RevertKind.DeletedAndRetyped
                        kindHeld != null -> kindHeld
                        else -> RevertKind.EditedLater
                    }
                hold(t, kind)
                return Resolution.Deferred
            }
            memory.remove(t)
            retypeGuard = null
            val kind =
                when {
                    sameWord(x, t.committed) -> null
                    !relatedEdit(t.typed, t.committed, x) -> null
                    viaPick -> RevertKind.SwitchedToSuggestion
                    else -> RevertKind.EditedLater
                }
            if (kind == null) return Resolution.None
            learn.emit(
                AutocorrectReverted(
                    learn.stamp(),
                    profile,
                    t.context,
                    t.typed,
                    t.committed,
                    kind,
                    x,
                )
            )
            return Resolution.Reported
        }
        memory.remove(t)
        learn.emit(
            WordReplaced(
                learn.stamp(),
                profile,
                t.context,
                t.committed,
                x,
                t.picked,
                learn.now() - t.at,
            )
        )
        return Resolution.Reported
    }

    private companion object {
        const val MAX_REVERTED = 16
    }
}
