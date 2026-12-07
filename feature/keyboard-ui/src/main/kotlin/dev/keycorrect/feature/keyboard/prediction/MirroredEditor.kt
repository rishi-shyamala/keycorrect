package dev.keycorrect.feature.keyboard.prediction

import dev.keycorrect.core.input.Graphemes
import dev.keycorrect.core.input.TextEditor

/**
 * The editor as [PredictiveInput] sees it: every edit passes through to [delegate] and updates the
 * [cache] from the edit itself, so the cache follows the editor without call sites mirroring it.
 *
 * The cache's text before the cursor excludes the composing word, which joins it when it is
 * committed or finished. The word is therefore tracked here, from the text of the last
 * [setComposingText]. The edit reaches the delegate first (a selection callback it reports
 * synchronously sees the cache as it was), then the cache. Deliberate invalidations (an edit whose
 * effect is not known, such as a delete the editor sizes) stay with the caller. Main thread only.
 */
internal class MirroredEditor(
    private val delegate: TextEditor,
    private val cache: TextContextCache,
) : TextEditor by delegate {
    /** The composing text the editor holds, as far as our own edits tell. */
    private var composing = ""

    /**
     * A delete sized from the cache was sent and the editor's matching echo (the cursor where that
     * delete leaves it) has not arrived yet. Until it does the cache may differ from the editor (a
     * rejected or truncated delete), so the next backspace asks the editor.
     */
    var deletesUnconfirmed = false
        private set

    /** The editor's echo of our latest edits arrived: a delete sized from the cache did its job. */
    fun confirmDeletes() {
        deletesUnconfirmed = false
    }

    /** The composing text was read back from the editor (it normalised it) as [text]. */
    fun adoptComposing(text: String) {
        composing = text
    }

    /** Forgets the cache and the composing text with it (a new field, a cursor move). */
    fun reset() {
        composing = ""
        cache.reset()
    }

    override fun commitText(text: CharSequence, newCursorPosition: Int) {
        delegate.commitText(text, newCursorPosition)
        composing = ""
        when (newCursorPosition) {
            1 -> cache.appendBefore(text.toString())
            // The cursor stays in front of the text: it is the start of what follows it.
            0 -> cache.prependAfter(text.toString())
            else -> cache.invalidate() // a position nothing here uses: read the editor again
        }
    }

    override fun setComposingText(text: CharSequence) {
        delegate.setComposingText(text)
        composing = text.toString()
    }

    override fun finishComposingText() {
        delegate.finishComposingText()
        cache.appendBefore(composing)
        composing = ""
    }

    override fun deleteSurroundingText(before: Int, after: Int) {
        delegate.deleteSurroundingText(before, after)
        if (cache.beforeKnown) cache.dropBefore(before)
        cache.dropAfter(after)
    }

    /** A backward delete: the editor decides what goes; the cache follows by one grapheme. */
    override fun deleteBackward(sensitive: Boolean) {
        delegate.deleteBackward(sensitive)
        if (cache.beforeKnown) cache.dropLastCluster()
    }

    /**
     * A backward delete after which the cache is dropped to be read afresh, for where it can't be
     * trusted to say what went (a range, a delete not yet confirmed).
     */
    fun deleteBackwardAndForget() {
        delegate.deleteBackward(false)
        cache.invalidate()
        deletesUnconfirmed = false
    }

    /**
     * Deletes the grapheme before the cursor, sized from the cache when it can say (no editor
     * read), else by the editor. The sized delete stays unconfirmed until [confirmDeletes].
     */
    fun deleteGraphemeBefore() {
        val length = cachedGraphemeLength()
        if (length > 0) {
            deletesUnconfirmed = true // before the call: a synchronous echo confirms it
            delegate.deleteSurroundingText(length, 0)
            if (cache.beforeKnown) cache.dropLastCluster()
        } else {
            deleteBackward(false)
        }
    }

    /** Length of the grapheme the cache says precedes the cursor; 0 when it cannot say. */
    private fun cachedGraphemeLength(): Int {
        val trusted =
            cache.beforeReadable &&
                !(cache.beforeTruncated && cache.before.length < MIN_CACHED_LOOKBEHIND)
        return if (trusted) Graphemes.lastClusterLength(cache.before) else 0
    }

    private companion object {
        /** A truncated cache shorter than this is not trusted to size a delete. */
        const val MIN_CACHED_LOOKBEHIND = 32
    }
}
