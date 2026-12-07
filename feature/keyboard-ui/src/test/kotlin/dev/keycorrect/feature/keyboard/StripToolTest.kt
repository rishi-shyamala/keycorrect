package dev.keycorrect.feature.keyboard

import android.text.InputType
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.snapshots.SnapshotStateObserver
import com.google.common.truth.Truth.assertThat
import dev.keycorrect.core.input.FieldProfile
import dev.keycorrect.core.layout.BuiltInLayouts
import dev.keycorrect.core.layout.KeyAction
import dev.keycorrect.core.layout.KeyboardComposer
import dev.keycorrect.core.settings.KeyboardSettings
import dev.keycorrect.feature.keyboard.clipboard.FakeClipboardEnvironment
import dev.keycorrect.feature.keyboard.clipboard.FakeClipboardEnvironment.Companion.clip
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** The strip tools: which show, when the strip is busy, and what they do. */
class StripToolTest {
    private val editor = SimEditor()
    private val backend = FakeBackend()
    private val clipboard = FakeClipboardEnvironment()
    private val controller: KeyboardController

    init {
        backend.predictor = ScriptedPredictor()
        controller =
            KeyboardController(
                editor,
                KeyboardComposer(BuiltInLayouts.repository()),
                testEnv(backend),
                clipboard = clipboard,
            )
        editor.onOperation = { editor.echo(controller) }
    }

    private val password = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD

    private fun start(inputType: Int = InputType.TYPE_CLASS_TEXT) {
        editor.setText("")
        controller.onStartInput(
            FieldProfile.from(inputType, 0),
            KeyboardSettings(),
            identity = EditorIdentity(1, "pkg", inputType, 0, null),
            initialSelStart = editor.cursor,
            initialSelEnd = editor.cursor,
        )
    }

    // ------------------------------------------------------------------ the pure rules

    @Test
    fun theStripIsBusyWithAnythingToShow() {
        assertThat(
                stripBusy(
                    fieldHasText = false,
                    stripEmpty = true,
                    composing = false,
                    selectionStrip = false,
                    hasClip = false,
                )
            )
            .isFalse()
        assertThat(
                stripBusy(
                    fieldHasText = false,
                    stripEmpty = false,
                    composing = false,
                    selectionStrip = false,
                    hasClip = false,
                )
            )
            .isTrue()
        assertThat(
                stripBusy(
                    fieldHasText = false,
                    stripEmpty = true,
                    composing = true,
                    selectionStrip = false,
                    hasClip = false,
                )
            )
            .isTrue()
        assertThat(
                stripBusy(
                    fieldHasText = false,
                    stripEmpty = true,
                    composing = false,
                    selectionStrip = true,
                    hasClip = false,
                )
            )
            .isTrue()
        assertThat(
                stripBusy(
                    fieldHasText = false,
                    stripEmpty = true,
                    composing = false,
                    selectionStrip = false,
                    hasClip = true,
                )
            )
            .isTrue()
    }

    @Test
    fun aFieldWithTextKeepsTheToolsAtTheEdgesEvenWithNothingElseToShow() {
        assertThat(
                stripBusy(
                    fieldHasText = true,
                    stripEmpty = true,
                    composing = false,
                    selectionStrip = false,
                    hasClip = false,
                )
            )
            .isTrue()
    }

    @Test
    fun sensitiveFieldsLoseEmojiAndClipboard() {
        assertThat(toolsFor(sensitive = false, clipboardAvailable = true))
            .containsExactly(
                StripTool.Edit,
                StripTool.Emoji,
                StripTool.Settings,
                StripTool.Clipboard,
            )
            .inOrder()
        assertThat(toolsFor(sensitive = true, clipboardAvailable = true))
            .containsExactly(StripTool.Edit, StripTool.Settings)
            .inOrder()
    }

    @Test
    fun clipboardIsHiddenWhenUnavailable() {
        assertThat(toolsFor(sensitive = false, clipboardAvailable = false))
            .containsExactly(StripTool.Edit, StripTool.Emoji, StripTool.Settings)
            .inOrder()
    }

    @Test
    fun editAndEmojiGoLeftSettingsAndClipboardRight() {
        val tools = toolsFor(sensitive = false, clipboardAvailable = true)
        assertThat(leftToolCount(tools)).isEqualTo(2)
        assertThat(leftToolCount(toolsFor(sensitive = true, clipboardAvailable = true)))
            .isEqualTo(1)
    }

    @Test
    fun toolsInterpolateFromEvenSlotsToTheEdges() {
        val slots = ToolSlots(count = 4, leftCount = 2, totalWidth = 400, edgeWidth = 32)
        // Idle: four equal 100 px slots.
        assertThat(slots.width(0f)).isEqualTo(100)
        assertThat((0..3).map { slots.x(it, 0f) }).containsExactly(0, 100, 200, 300).inOrder()
        // Busy: 32 px buttons, two flush left and two flush right.
        assertThat(slots.width(1f)).isEqualTo(32)
        assertThat((0..3).map { slots.x(it, 1f) }).containsExactly(0, 32, 336, 368).inOrder()
        // Halfway is the midpoint.
        assertThat(slots.width(0.5f)).isEqualTo(66)
        assertThat(slots.x(3, 0.5f)).isEqualTo(334)
        // One left tool, one right (sensitive field).
        val two = ToolSlots(count = 2, leftCount = 1, totalWidth = 400, edgeWidth = 32)
        assertThat((0..1).map { two.x(it, 1f) }).containsExactly(0, 368).inOrder()
    }

    @Test
    fun suggestionsCollapseTheToolsAndATapRevealsThem() {
        assertThat(
                stripToolsMode(suggestionsShown = false, autofillActive = false, revealed = false)
            )
            .isEqualTo(StripToolsMode.Full)
        assertThat(
                stripToolsMode(suggestionsShown = true, autofillActive = false, revealed = false)
            )
            .isEqualTo(StripToolsMode.Collapsed)
        assertThat(stripToolsMode(suggestionsShown = true, autofillActive = false, revealed = true))
            .isEqualTo(StripToolsMode.Revealed)
        // Autofill chips and a stale reveal on an idle strip keep today's layout.
        assertThat(stripToolsMode(suggestionsShown = true, autofillActive = true, revealed = false))
            .isEqualTo(StripToolsMode.Full)
        assertThat(
                stripToolsMode(suggestionsShown = false, autofillActive = false, revealed = true)
            )
            .isEqualTo(StripToolsMode.Full)
    }

    @Test
    fun theToolsFoldIntoTheChevronAndFanOutFromIt() {
        val full = ToolSlots(count = 4, leftCount = 2, totalWidth = 400, edgeWidth = 32)
        val slots = CollapseSlots(full, chevronWidth = 48)
        // c = 0 is the Full layout, whatever r is.
        assertThat((0..3).map { slots.toolX(it, 1f, 0f, 0f) })
            .containsExactly(0, 32, 336, 368)
            .inOrder()
        assertThat(slots.toolWidth(1f, 0f, 0f)).isEqualTo(32)
        assertThat(slots.contentX(0f)).isEqualTo(64)
        assertThat(slots.contentWidth(0f)).isEqualTo(272)
        assertThat(slots.chevronX(0f)).isEqualTo(-48)
        // Collapsed: every tool sits on the chevron, invisible; the content takes the rest.
        assertThat((0..3).map { slots.toolX(it, 1f, 1f, 0f) }).containsExactly(0, 0, 0, 0)
        assertThat(slots.toolWidth(1f, 1f, 0f)).isEqualTo(48)
        assertThat(CollapseSlots.toolAlpha(1f, 0f)).isEqualTo(0f)
        assertThat(slots.contentX(1f)).isEqualTo(48)
        assertThat(slots.contentWidth(1f)).isEqualTo(352)
        assertThat(slots.chevronX(1f)).isEqualTo(0)
        assertThat(CollapseSlots.contentAlpha(1f, 1f, 0f)).isEqualTo(1f)
        // Revealed: 88 px slots right of the chevron, full size and opaque; the content hidden.
        assertThat((0..3).map { slots.toolX(it, 1f, 1f, 1f) })
            .containsExactly(48, 136, 224, 312)
            .inOrder()
        assertThat(slots.toolWidth(1f, 1f, 1f)).isEqualTo(88)
        assertThat(CollapseSlots.toolAlpha(1f, 1f)).isEqualTo(1f)
        assertThat(CollapseSlots.contentAlpha(1f, 1f, 1f)).isEqualTo(0f)
        assertThat(CollapseSlots.iconProgress(1f, 1f, 1f)).isEqualTo(0f)
        // Halfway through a reveal.
        assertThat(slots.toolX(3, 1f, 1f, 0.5f)).isEqualTo(156)
        assertThat(slots.toolWidth(1f, 1f, 0.5f)).isEqualTo(68)
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class) // virtual time
    fun anEmptiedStripIsHeldBrieflySoAGapNeverShows() = runTest {
        val source = MutableSharedFlow<Boolean>()
        val seen = mutableListOf<Boolean>()
        val job = launch { source.holdFalse(SUGGESTIONS_HOLD_MILLIS).collect { seen += it } }
        runCurrent()
        source.emit(true)
        runCurrent()
        assertThat(seen).containsExactly(true)
        // A word is committed: the strip empties, and the next-word predictions arrive soon.
        source.emit(false)
        advanceTimeBy(SUGGESTIONS_HOLD_MILLIS / 2)
        source.emit(true)
        advanceTimeBy(SUGGESTIONS_HOLD_MILLIS * 2)
        assertThat(seen).containsExactly(true)
        // A strip that stays empty gives way once the hold is over.
        source.emit(false)
        advanceTimeBy(SUGGESTIONS_HOLD_MILLIS - 1)
        assertThat(seen).containsExactly(true)
        advanceTimeBy(2)
        assertThat(seen).containsExactly(true, false).inOrder()
        job.cancel()
    }

    @Test
    fun theNeverSuggestPromptAndSelectionStripAreNotSuggestions() {
        start()
        controller.onKey(KeyAction.Text("h"))
        controller.onKey(KeyAction.Text("i"))
        assertThat(controller.suggestionsAllowed).isTrue()
        editor.setSelection(0, 2)
        assertThat(controller.suggestionsAllowed).isFalse()
        assertThat(controller.suggestionsShown).isFalse()
    }

    // ------------------------------------------------------------------ on the controller

    @Test
    fun revealedToolsGiveWayToTheNextKeystrokeOrAToolTap() {
        start()
        controller.toggleToolsRevealed()
        assertThat(controller.toolsRevealed).isTrue()
        controller.toggleToolsRevealed()
        assertThat(controller.toolsRevealed).isFalse()
        controller.toggleToolsRevealed()
        controller.onKey(KeyAction.Text("h"))
        assertThat(controller.toolsRevealed).isFalse()
        controller.toggleToolsRevealed()
        controller.onTool(StripTool.Settings) {}
        assertThat(controller.toolsRevealed).isFalse()
        controller.toggleToolsRevealed()
        start()
        assertThat(controller.toolsRevealed).isFalse()
    }

    @Test
    fun revealedToolsResetWhenTheSelectionStripShowsOrHides() {
        start()
        controller.onKey(KeyAction.Text("h"))
        controller.onKey(KeyAction.Text("i"))
        controller.toggleToolsRevealed()
        editor.setSelection(0, 2)
        assertThat(controller.selectionStripVisible).isTrue()
        assertThat(controller.toolsRevealed).isFalse()
        controller.toggleToolsRevealed()
        editor.setSelection(2, 2)
        assertThat(controller.selectionStripVisible).isFalse()
        assertThat(controller.toolsRevealed).isFalse()
    }

    @Test
    fun theStripIsIdleUntilTyping() {
        start()
        assertThat(controller.stripBusy).isFalse()
        controller.onKey(KeyAction.Text("h"))
        assertThat(controller.stripBusy).isTrue()
    }

    @Test
    fun theToolsStayCompactWhileTheFieldHasText() {
        start()
        controller.onKey(KeyAction.Text("h"))
        controller.onKey(KeyAction.Space)
        // A separator ended the word and there are no suggestions, but the field has text.
        assertThat(controller.stripBusy).isTrue()
        controller.onKey(KeyAction.Backspace)
        controller.onKey(KeyAction.Backspace)
        assertThat(editor.text.toString()).isEmpty()
        assertThat(controller.stripBusy).isFalse()
    }

    @Test
    fun aCursorMovedBackToTheStartOfTextIsNotAnEmptyField() {
        start()
        controller.onKey(KeyAction.Text("h"))
        controller.onKey(KeyAction.Space)
        editor.setSelection(0, 0)
        assertThat(controller.stripBusy).isTrue()
    }

    @Test
    fun aFreshClipMakesTheStripBusyUntilDismissed() {
        start()
        clipboard.fresh = clip(1, "copied")
        assertThat(controller.stripBusy).isTrue()
        controller.clipboards.dismissClipChip(1)
        assertThat(controller.stripBusy).isFalse()
    }

    @Test
    fun aKeystrokeWithinABusyStripDoesNotWakeTheBusyWatcher() {
        // What rememberBusyProgress watches: a derived Boolean, invalidated only when it flips.
        start()
        val busy = derivedStateOf { controller.stripBusy }
        var wakeups = 0
        val observer = SnapshotStateObserver { it() }
        observer.start()
        try {
            val scope = Any()
            lateinit var watch: (Any) -> Unit
            watch = {
                wakeups++
                observer.observeReads(scope, watch) { busy.value }
            }
            observer.observeReads(scope, watch) { busy.value }
            "hello wor"
                .forEach {
                    controller.onKey(KeyAction.Text(it.toString()))
                    Snapshot.sendApplyNotifications()
                }
            // Idle to busy on the first letter, and no more while typing on.
            assertThat(wakeups).isEqualTo(1)
        } finally {
            observer.stop()
            observer.clear()
        }
    }

    @Test
    fun theControllerListsTheFieldsTools() {
        start()
        assertThat(controller.tools).contains(StripTool.Clipboard)
        clipboard.enabled = false
        assertThat(controller.tools).doesNotContain(StripTool.Clipboard)
        clipboard.enabled = true
        start(password)
        assertThat(controller.tools).containsExactly(StripTool.Edit, StripTool.Settings).inOrder()
    }

    @Test
    fun theEditToolTogglesTheEditingPanel() {
        start()
        controller.onTool(StripTool.Edit) {}
        assertThat(controller.panel).isEqualTo(KeyboardPanel.Editing)
        controller.onTool(StripTool.Edit) {}
        assertThat(controller.panel).isEqualTo(KeyboardPanel.Keys)
    }

    @Test
    fun theEditToolIsSelectedOnlyWhileTheEditingPanelIsOpen() {
        start()
        assertThat(controller.editToolSelected).isFalse()
        controller.onTool(StripTool.Edit) {}
        assertThat(controller.editToolSelected).isTrue()
        controller.onTool(StripTool.Edit) {}
        assertThat(controller.editToolSelected).isFalse()
        controller.showPanel(KeyboardPanel.Emoji)
        assertThat(controller.editToolSelected).isFalse()
    }

    @Test
    fun selectionEventsNeverSelectTheEditTool() {
        start()
        "hello world".forEach { controller.onKey(KeyAction.Text("$it")) }
        // A range appears (selection strip), grows, is replaced and collapses again.
        for ((a, b) in listOf(0 to 5, 0 to 11, 6 to 11, 11 to 11)) {
            editor.setSelection(a, b)
            controller.onSelectionChanged(a, b, a, b)
            assertThat(controller.editToolSelected).isFalse()
        }
        controller.editing.expandSelection(SelectionUnit.Word)
        controller.editing.cycleCase()
        assertThat(controller.editToolSelected).isFalse()
        assertThat(controller.panel).isEqualTo(KeyboardPanel.Keys)
    }

    @Test
    fun theButtonsOpenTheirPanels() {
        start()
        controller.onTool(StripTool.Emoji) {}
        assertThat(controller.panel).isEqualTo(KeyboardPanel.Emoji)
        controller.showPanel(KeyboardPanel.Keys)
        controller.onTool(StripTool.Clipboard) {}
        assertThat(controller.panel).isEqualTo(KeyboardPanel.Clipboard)
    }

    @Test
    fun settingsCallsTheHostAndLeavesThePanelAlone() {
        start()
        var opened = 0
        controller.onTool(StripTool.Settings) { opened++ }
        assertThat(opened).isEqualTo(1)
        assertThat(controller.panel).isEqualTo(KeyboardPanel.Keys)
    }

    @Test
    fun emojiAndClipboardStayClosedInASensitiveField() {
        start(password)
        controller.onTool(StripTool.Emoji) {}
        assertThat(controller.panel).isEqualTo(KeyboardPanel.Keys)
        controller.onTool(StripTool.Clipboard) {}
        assertThat(controller.panel).isEqualTo(KeyboardPanel.Keys)
    }

    // ------------------------------------------------------------------ editor reads

    @Test
    fun aSensitiveFieldIsNeverReadAndItsToolsStayCompactDownToZero() {
        start(password)
        controller.onKey(KeyAction.Text("a"))
        controller.onKey(KeyAction.Text("b"))
        assertThat(controller.stripBusy).isTrue()
        controller.onKey(KeyAction.Backspace)
        controller.onKey(KeyAction.Backspace)
        assertThat(editor.text.toString()).isEmpty()
        // Text was seen and can't be checked, so the field still counts as having text.
        assertThat(controller.stripBusy).isTrue()
        controller.onKey(KeyAction.Backspace)
        assertThat(controller.stripBusy).isTrue()
        assertThat(editor.afterCalls).isEqualTo(0)
    }

    @Test
    fun aNewFieldForgetsTheTextSeenInTheLastOne() {
        start()
        controller.onKey(KeyAction.Text("h"))
        assertThat(controller.stripBusy).isTrue()
        start()
        assertThat(controller.stripBusy).isFalse()
    }

    @Test
    fun typingInANormalFieldAddsNoStripReads() {
        start()
        // The first letter makes the predictor read its context once; the strip never asks.
        controller.onKey(KeyAction.Text("h"))
        val before = editor.afterCalls
        controller.onKey(KeyAction.Text("i"))
        controller.onKey(KeyAction.Space)
        controller.onKey(KeyAction.Text("a"))
        assertThat(editor.afterCalls).isEqualTo(before)
    }

    @Test
    fun aCursorSittingAtZeroIsReadOnlyOnce() {
        start()
        controller.onKey(KeyAction.Text("h"))
        controller.onKey(KeyAction.Backspace)
        val afterFirst = editor.afterCalls
        repeat(3) { controller.onKey(KeyAction.Backspace) }
        assertThat(editor.afterCalls).isEqualTo(afterFirst)
        assertThat(controller.stripBusy).isFalse()
    }
}
