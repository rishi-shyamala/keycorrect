package dev.keycorrect.core.learning

import dev.keycorrect.core.engineapi.FieldClass
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The outcome classifier's output: small, model-agnostic updates (docs/PLAN.md §6.3). Weights are
 * relative (1.0 = one ordinary typed word). The classifier is pure: events in, updates out.
 */
@Serializable
sealed interface LearningUpdate {
    /** Evidence the user uses [word] after [context] (context may be empty). */
    @Serializable
    @SerialName("W")
    data class WordUsed(val context: List<String>, val word: String, val weight: Float) :
        LearningUpdate

    /** Evidence for a word missing from every dictionary (row 4); promoted by the model's rules. */
    @Serializable
    @SerialName("N")
    data class NewWordEvidence(val word: String, val sessionId: Long, val weight: Float) :
        LearningUpdate

    /**
     * Add to the user dictionary now (explicit add, or implicit add from enough keeps, rows 6/7).
     */
    @Serializable
    @SerialName("A")
    data class AddUserWord(val word: String, val reason: Reason) : LearningUpdate {
        enum class Reason {
            Explicit,
            RevertedAutocorrect,
            Promoted,
        }
    }

    /**
     * Correction memory: typed → target, in a context bucket; delta > 0 favours, < 0 disfavours.
     */
    @Serializable
    @SerialName("C")
    data class CorrectionEvidence(
        val typed: String,
        val target: String,
        val contextBucket: String,
        val delta: Float,
    ) : LearningUpdate

    /**
     * The user undid the autocorrection [typed] -> [corrected] and the restored [typed] was
     * finished unchanged (rows 6/7: "keep [typed]"). One keep is only evidence; the model counts
     * keeps per word and per pair and adds [typed] to the user dictionary / suppresses the pair
     * when the runtime-configurable thresholds are reached (`PersonalModel.updateThresholds`).
     */
    @Serializable
    @SerialName("R")
    data class RevertKept(val typed: String, val corrected: String) : LearningUpdate

    /** Never correct [typed] to [target] again (rows 8, and rows 6/7 once enough keeps counted). */
    @Serializable
    @SerialName("S")
    data class SuppressCorrection(val typed: String, val target: String) : LearningUpdate

    /** Never suggest [word] (row 11). */
    @Serializable @SerialName("B") data class BlockWord(val word: String) : LearningUpdate

    /** Touch offsets from a word the user accepted (§6.1 touch model, §6.5 keyboard fit). */
    @Serializable
    @SerialName("T")
    data class TouchEvidence(val touchKey: String, val samples: List<TouchSample>) : LearningUpdate

    /**
     * Ranking preference: [preferred] should have outranked [other] for [typed] in this context
     * (pairwise example for the fusion ranker, §6.1). [weight] scales visibility/confidence.
     */
    @Serializable
    @SerialName("P")
    data class Preference(
        val typed: String,
        val context: List<String>,
        val preferred: String,
        val other: String,
        val weight: Float,
        /** Field class of the event it came from (for the feature extraction's context bucket). */
        val field: FieldClass = FieldClass.Text,
    ) : LearningUpdate

    /** One autocorrection outcome for the adaptive threshold: true = reverted. */
    @Serializable
    @SerialName("O")
    data class AutocorrectOutcome(val reverted: Boolean) : LearningUpdate

    /** Phrase-gate feedback (rows 18–20). */
    @Serializable
    @SerialName("F")
    data class PhraseFeedback(val offeredWords: Int, val acceptedWords: Int) : LearningUpdate

    /**
     * A contextual conflict with the built-in language model: after [prev] the user wanted
     * [preferred] (and, when known, not [other]). Feeds the built-in tune overlay (a slight, capped
     * nudge of the base log-probability); [weight] is in tune-score units.
     */
    @Serializable
    @SerialName("U")
    data class BaseTuneEvidence(
        val prev: String,
        val preferred: String,
        val other: String?,
        val weight: Float,
    ) : LearningUpdate

    /** Casing preference (row 13): the user typed [surface] for the lowercase key mid-sentence. */
    @Serializable @SerialName("K") data class CasingEvidence(val surface: String) : LearningUpdate
}
