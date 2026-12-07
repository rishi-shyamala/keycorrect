# KeyCorrect: Phase 11 plan (simplification)

Goal (PLAN §17, N-5): less complexity with no feature or performance loss. Not only fewer lines:
each part removes a place where the same thing exists in several shapes kept in sync by hand.
Decisions N-28 to N-33 (user, 2026-12-06).

Baseline (2026-12-06, `main` at ffc3ecc): about 53.5k lines of app code (main source sets, excluding
tools, benchmarks and downloaded data), 40.7k lines of tests, 7.6k lines of `tools/eval`.

## Checks for every part

- The CI command (docs/DEVELOPMENT.md) passes.
- Tap, learn and swipe evals byte-identical with `--threads 1` (timing lines aside), unless the part
  says otherwise and a decision allows it.
- `tools/profile/profile.sh`: no regression.
- Old backups and old databases still load (migration and golden tests).
- Reviewer agent before push; one PR per part, against `main`.

## Parts

### 11a. Learned data in one format (N-28, N-29)
Today a learned fact has four shapes (in-memory model, `*Row`, the backup's `*Entry`, 14 SQL
tables) plus a hand-written journal text format. After: the `*Row` types are `@Serializable`.
- The backup's `LearningSection` holds the rows directly; the `*Entry` copies and the learning half
  of `TransferMapper` go. The backup JSON stays byte-identical (golden test).
- The database keeps the whole `PersistedLearning` as one serialized row (schema v7). Migration v6 -> v7
  reads the old tables once (the only code left of the table-by-table reader) and drops them.
- Journal payloads use the same serializer; `JournalCodec` goes. Migration v6 -> v7 drops the old
  journal (at most 24 h of "forget recent learning" history, once).
- `LearningStore` shrinks to load / commit / replaceAll / journalSince / clear.

### 11b. One model of the editor's text (`:feature:keyboard-ui`)
- One editor wrapper keeps the text window, selection and composing region in step with every edit
  (today ~30 hand-written `TextContextCache` updates, the selection in three places, `composingNow`
  synced by hand in nine places).
- One "replace the word before the cursor" primitive for the ten paths that do it today (autocorrect,
  undo, strip pick, emoji, keep literal, swipe commit/replace/delete, re-correction, recompose).
- One correction ledger instead of six overlapping records (undo, pending revert, edit session, retype
  guard, reverted words, tracked correction).
- Swipe typing state moves into its own class. `DecoderLoop`'s four submit paths share one runner.
- Emulator check of typing, undo, swipe and re-correction.

### 11c. One candidate path and one score in the decoder (N-30)
- The user's words join the search as an overlay on the dictionary trie, so typing and swiping each
  search one lexicon; `WordAligner` and the per-keystroke linear scan go. The learn eval may change
  (user words compete in the same pool); kept if it is equal or better.
- The ranker, the LM bonus and the forced fixes (contractions, pronoun "I") become parts of one score
  sorted once, instead of patches with scores tuned to clear the policy's margins. The missing-space
  split is judged inside `AutocorrectPolicy`.
- The reranker reuses the first decode instead of decoding again for its bonus.
- `Personalization.None` is a real null object; the dictionary's duplicate lookups go.

### 11d. Settings defined once
- One list of setting definitions (name, default, range) drives DataStore read/write, backup
  export/import and clamping; `SettingsCompletenessTest` and the backup's `SettingType` copy go.
- Settings screens: a switch-row helper, a generic enum picker, one generic personal-data list screen.

### 11e. Packs and modules (N-32)
- One signed-pack loader (one problem type, one load/retry/restart policy) for voice, swipe and neural.
- Third-party plugins are dropped: `:sampleplugin`, the approval UI and plugin discovery go; the
  built-in `:engine` process keeps its AIDL contract.
- `:core:ime` and `:core:clipboard` fold into `:app`; `DictionaryWriter` moves to `tools/dictbuild`.

### 11f. Settled switches and finished experiments (N-31, N-33)
- Config switches that only ever run at their default are hard-coded (among them the swipe intention
  gate, N-11, and the split autocorrect switch, N-16); per-field usage is checked first.
- Finished eval experiments go: `SwipeReplay` (N-23), the two rerank arms, sweeps.
