package dev.keycorrect.core.transfer

import dev.keycorrect.core.learning.model.BlockRow
import dev.keycorrect.core.learning.model.CandidateWordRow
import dev.keycorrect.core.learning.model.CasingRow
import dev.keycorrect.core.learning.model.CorrectionRow
import dev.keycorrect.core.learning.model.KeepRow
import dev.keycorrect.core.learning.model.NgramRow
import dev.keycorrect.core.learning.model.OutcomeRow
import dev.keycorrect.core.learning.model.SentenceRow
import dev.keycorrect.core.learning.model.SuppressionRow
import dev.keycorrect.core.learning.model.TuneRow
import dev.keycorrect.core.learning.model.UserWordRow
import kotlinx.serialization.Serializable

/*
 * The data model of a `.kcbackup` file (docs/TRANSFER.md). Plain data classes with no Android and
 * no core/data dependency; the app maps its stores to and from these. Every field added after
 * format 1 must have a default so older files still decode.
 */

/** The newest file format this build writes and reads. A larger number in a file is refused. */
const val FORMAT_VERSION = 1

/** The device a backup came from, or the one importing it. */
@Serializable
data class DeviceProfile(
    val model: String,
    val screenWidthPx: Int,
    val screenHeightPx: Int,
    val densityDpi: Int,
    val smallestWidthDp: Int,
    val keyHeightDp: Int,
    val numberRow: Boolean,
)

@Serializable
data class TransferManifest(
    val formatVersion: Int,
    val appVersion: String,
    val createdAtMillis: Long,
    val device: DeviceProfile,
)

/** What a [SettingValue] holds. */
@Serializable
enum class SettingType {
    Bool,
    Int,
    Float,
    Text,
}

/** One typed setting, stored as text so the JSON is uniform. */
@Serializable
data class SettingValue(val type: SettingType, val value: String) {
    fun asBoolean(): Boolean? =
        if (type == SettingType.Bool) value.toBooleanStrictOrNull() else null

    fun asInt(): Int? = if (type == SettingType.Int) value.toIntOrNull() else null

    fun asFloat(): Float? = if (type == SettingType.Float) value.toFloatOrNull() else null

    fun asText(): String? = if (type == SettingType.Text) value else null

    companion object {
        fun of(v: Boolean) = SettingValue(SettingType.Bool, v.toString())

        fun of(v: Int) = SettingValue(SettingType.Int, v.toString())

        fun of(v: Float) = SettingValue(SettingType.Float, v.toString())

        fun of(v: String) = SettingValue(SettingType.Text, v)
    }
}

/**
 * Settings keyed by their preference-store key (e.g. `key_height_dp`). Unknown keys are carried
 * along; the app ignores the ones it does not know and sanitizes the rest.
 */
@Serializable
data class SettingsSection(val values: Map<String, SettingValue>) {
    /** The keys in this section that depend on the screen ([SCREEN_TIED_KEYS]). */
    internal val screenTiedKeys: Set<String>
        get() = values.keys.filterTo(HashSet()) { it in SCREEN_TIED_KEYS }

    companion object {
        private val SIZE_KEYS =
            listOf(
                "key_height_dp",
                "edge_padding_dp",
                "key_gap_dp",
                "bottom_key_width",
                "mode_enter_key_width",
            )

        /**
         * The ids of the size profiles (core/settings `SizeProfile.id`; a test keeps them in sync).
         */
        private val SIZE_PROFILE_IDS =
            listOf("phone_portrait", "phone_landscape", "tablet_portrait", "tablet_landscape")

        /**
         * Sizes, global and per profile (`key_height_dp@phone_landscape`), that only make sense on
         * the screen they were tuned for (decision T-4).
         */
        val SCREEN_TIED_KEYS: Set<String> =
            SIZE_KEYS.flatMap { key -> listOf(key) + SIZE_PROFILE_IDS.map { "$key@$it" } }.toSet()
    }
}

/** A word the user added or accepted (core/data `UserWord`); [frequency] is 1..255. */
@Serializable
data class DictWord(
    val word: String,
    val frequency: Int,
    val locale: String? = null,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
)

/** A text shortcut; [mode] is `SUGGEST` or `AUTO_EXPAND`. */
@Serializable
data class ShortcutEntry(
    val trigger: String,
    val expansion: String,
    val mode: String = "SUGGEST",
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
)

@Serializable
data class DictionarySection(
    val words: List<DictWord> = emptyList(),
    val learnedWords: List<UserWordRow> = emptyList(),
    val blockedWords: List<BlockRow> = emptyList(),
    val shortcuts: List<ShortcutEntry> = emptyList(),
)

@Serializable
data class EmojiRecent(val emoji: String, val base: String, val lastUsed: Long, val useCount: Int)

@Serializable
data class EmojiVariant(val base: String, val variant: String, val updatedAt: Long = 0)

@Serializable
data class LearningSection(
    /** The model's active clock; [NgramRow.lastActiveMillis] and friends are relative to it. */
    val activeClockMillis: Long = 0,
    val ngrams: List<NgramRow> = emptyList(),
    val corrections: List<CorrectionRow> = emptyList(),
    /** Built-in tune overlay (N-26); absent in older backups. */
    val tune: List<TuneRow> = emptyList(),
    /** Lifetime counters for the LLM-tuning readiness note (N-27); absent in older backups. */
    val wordsLearned: Long = 0,
    val contextCorrections: Long = 0,
    val suppressions: List<SuppressionRow> = emptyList(),
    val candidates: List<CandidateWordRow> = emptyList(),
    val casing: List<CasingRow> = emptyList(),
    val keeps: List<KeepRow> = emptyList(),
    val sentences: List<SentenceRow> = emptyList(),
    val outcomes: List<OutcomeRow> = emptyList(),
    /** Live ranker weights (checkpoint -1), index order; empty when nothing was learned. */
    val rankerWeights: List<Double> = emptyList(),
    val rankerUpdates: Long = 0,
    val emojiRecents: List<EmojiRecent> = emptyList(),
    val emojiVariants: List<EmojiVariant> = emptyList(),
)

/** Decayed weighted sums for one key (`TouchRow`): mean x = [sumX] / [weight]. */
@Serializable
data class TouchKeyStats(
    /** The key's character as a UTF-16 code. */
    val char: Int,
    val samples: Int,
    val weight: Double,
    val sumX: Double,
    val sumY: Double,
    val sumXX: Double,
    val sumYY: Double,
    val lastActiveMillis: Long = 0,
)

/** One touch-statistics bucket, keyed by the layout's `InputProfile.touchKey`. */
@Serializable
data class TouchBucket(
    val touchKey: String,
    val words: Int = 0,
    val keys: List<TouchKeyStats> = emptyList(),
)

@Serializable data class TouchSection(val buckets: List<TouchBucket> = emptyList())

/** Everything in a backup. */
data class TransferBundle(
    val manifest: TransferManifest,
    val settings: SettingsSection,
    val dictionary: DictionarySection,
    val learning: LearningSection,
    val touch: TouchSection,
)
