package dev.keycorrect.core.learning.model

import dev.keycorrect.core.learning.LearningUpdate
import kotlinx.serialization.json.Json

/**
 * The one serialized form of learned data outside the backup file: the database keeps the state
 * ([PersistedLearning]) and each journal entry ([LearningUpdate]) as JSON. Defaults are written, so
 * a later change of a default never changes what an old file means; unknown keys are ignored.
 * Non-finite doubles are allowed: one stray Infinity in a learned sum must never block every later
 * save (this is internal storage, not the backup format).
 */
object LearningJson {
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
        allowSpecialFloatingPointValues = true
    }

    fun encodeState(state: PersistedLearning): ByteArray =
        json.encodeToString(PersistedLearning.serializer(), state).toByteArray(Charsets.UTF_8)

    /** @throws kotlinx.serialization.SerializationException when [bytes] are not a state. */
    fun decodeState(bytes: ByteArray): PersistedLearning =
        json.decodeFromString(PersistedLearning.serializer(), String(bytes, Charsets.UTF_8))

    fun encodeUpdate(update: LearningUpdate): String =
        json.encodeToString(LearningUpdate.serializer(), update)

    /** Null for corrupt or unknown (newer) payloads, so one bad entry never fails a load. */
    fun decodeUpdate(text: String): LearningUpdate? =
        try {
            json.decodeFromString(LearningUpdate.serializer(), text)
        } catch (_: IllegalArgumentException) { // SerializationException is one
            null
        }
}
