package dev.keycorrect.core.dictionary

/** A `(word id, natural-log probability)` pair, for tests that compare whole successor lists. */
data class Successor(val id: Int, val logProb: Float)

/** Up to [k] most probable bigram successors of [w1]. */
fun Dictionary.topSuccessors(w1: Int, k: Int): List<Successor> {
    if (k <= 0) return emptyList()
    val ids = IntArray(k)
    val lps = FloatArray(k)
    val n = topSuccessors(w1, k, ids, lps)
    return List(n) { Successor(ids[it], lps[it]) }
}

/** Up to [k] most probable trigram successors of ([w1], [w2]). */
fun Dictionary.topSuccessors(w1: Int, w2: Int, k: Int): List<Successor> {
    if (k <= 0) return emptyList()
    val ids = IntArray(k)
    val lps = FloatArray(k)
    val n = topSuccessors(w1, w2, k, ids, lps)
    return List(n) { Successor(ids[it], lps[it]) }
}

/** All word ids at [node]. */
fun Dictionary.wordIdsAt(node: Int): IntArray = IntArray(wordIdCountAt(node)) { wordIdAt(node, it) }
