package dev.keycorrect.core.transfer

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import org.junit.Test

/**
 * The files of a backup are part of a public format: a fixed set of sections written by an earlier
 * build must decode and encode to the same bytes (docs/TRANSFER.md).
 */
class GoldenTest {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private fun resource(name: String) =
        checkNotNull(javaClass.getResourceAsStream("/golden/$name")) { name }
            .readBytes()
            .toString(Charsets.UTF_8)

    private fun <T> roundTrips(name: String, serializer: KSerializer<T>) {
        val text = resource(name)
        assertThat(json.encodeToString(serializer, json.decodeFromString(serializer, text)))
            .isEqualTo(text)
    }

    @Test fun dictionary() = roundTrips("dictionary.json", DictionarySection.serializer())

    @Test fun learning() = roundTrips("learning.json", LearningSection.serializer())

    @Test fun touch() = roundTrips("touch.json", TouchSection.serializer())

    @Test
    fun oldLearningFileWithOnlyRequiredFieldsDecodes() {
        val old =
            """{"ngrams":[{"order":1,"key":"a","weight":1.0}],""" +
                """"corrections":[{"typed":"a","target":"b","score":1.0}],""" +
                """"keeps":[{"typed":"a","count":2}],"sentences":[{"text":"t","timeMillis":1}],""" +
                """"outcomes":[{"kind":0,"timeMillis":1,"a":1}]}"""
        val s = json.decodeFromString(LearningSection.serializer(), old)
        assertThat(s.ngrams.single().lastActiveMillis).isEqualTo(0)
        assertThat(s.corrections.single().bucket).isEmpty()
        assertThat(s.keeps.single().corrected).isEmpty()
        assertThat(s.sentences.single().sessionId).isEqualTo(0)
        assertThat(s.outcomes.single().b).isEqualTo(0)
    }
}
