package dev.keycorrect.core.learning.model

import com.google.common.truth.Truth.assertThat
import kotlin.random.Random
import kotlin.system.measureNanoTime
import org.junit.Test

/** Sanity check of the flush cost: one serialized state of 50,000 n-grams (time is only logged). */
class LearningJsonSizeTest {
    @Test
    fun fiftyThousandNgramsSerializeAndRoundTrip() {
        val rnd = Random(1)
        val state =
            PersistedLearning(
                ngrams =
                    List(50_000) {
                        NgramRow(1 + it % 3, "word$it next$it", rnd.nextDouble() * 10, it.toLong())
                    }
            )
        var bytes = ByteArray(0)
        repeat(3) { measureNanoTime { bytes = LearningJson.encodeState(state) } } // warm up
        val encodeMs = measureNanoTime { bytes = LearningJson.encodeState(state) } / 1_000_000.0
        var back: PersistedLearning? = null
        val decodeMs = measureNanoTime { back = LearningJson.decodeState(bytes) } / 1_000_000.0
        println(
            "LearningJson 50k ngrams: ${bytes.size} bytes, encode ${encodeMs} ms, decode ${decodeMs} ms"
        )
        assertThat(back).isEqualTo(state)
    }
}
