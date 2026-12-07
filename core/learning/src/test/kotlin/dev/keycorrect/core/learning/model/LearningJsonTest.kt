package dev.keycorrect.core.learning.model

import com.google.common.truth.Truth.assertThat
import dev.keycorrect.core.learning.LearningUpdate
import org.junit.Test

class LearningJsonTest {
    @Test
    fun aNonFiniteWeightStillSavesAndLoads() {
        val state =
            PersistedLearning(
                ngrams =
                    listOf(
                        NgramRow(1, "a", Double.POSITIVE_INFINITY, 0),
                        NgramRow(1, "b", Double.NaN, 0),
                    )
            )
        val back = LearningJson.decodeState(LearningJson.encodeState(state))
        assertThat(back.ngrams[0].weight).isPositiveInfinity()
        assertThat(back.ngrams[1].weight).isNaN()
    }

    @Test
    fun journalUpdatesRoundTripAndGarbageIsNull() {
        val update = LearningUpdate.RevertKept("teh", "the")
        assertThat(LearningJson.decodeUpdate(LearningJson.encodeUpdate(update))).isEqualTo(update)
        assertThat(LearningJson.decodeUpdate("W|old|text|format")).isNull()
        assertThat(LearningJson.decodeUpdate("""{"type":"from-the-future"}""")).isNull()
    }
}
