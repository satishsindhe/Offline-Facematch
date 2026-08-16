package com.facematch.sdk

import kotlin.math.exp

/**
 * Stateless face comparison.
 *
 * faceSimilarityScore — sigmoid-calibrated cosine similarity [0, 100].
 *
 * Raw cosine from buffalo_sc (MobileFaceNet / ArcFace) embeddings:
 *   Genuine (same-person) pairs  : ~0.38 – 0.65
 *   Impostor (different person)  : ~0.05 – 0.32
 *
 * A sigmoid centred in the measured separation band is applied:
 *   score = sigmoid(K * (rawCosine − MID)) * 100
 *   K = 47,  MID = 0.338
 *
 * Key calibration points:
 *   raw 0.375 ->  ~85 %   (low genuine / long age gap)
 *   raw 0.351 ->  ~65 %   (Possible Match boundary)
 *   raw 0.320 ->  ~30 %   (upper documented impostor range)
 *   raw 0.200 ->   <1 %   (clear impostor)
 *
 * Match tiers:
 *   >= 80 %  ->  Match
 *   65-79 %  ->  Possible Match
 *   <  65 %  ->  No Match
 */
object FaceMatcherHelper {

    // Sigmoid calibration parameters — must stay in sync with Python matcher.py
    private const val SIG_MID = 0.338
    private const val SIG_K   = 47.0

    // Score-space thresholds (applied after sigmoid mapping)
    private const val THRESHOLD_MATCH    = 80.0f
    private const val THRESHOLD_POSSIBLE = 65.0f

    enum class MatchStatus(val label: String, val emoji: String) {
        MATCH("Match",                "✅"),
        POSSIBLE_MATCH("Possible Match", "⚠️"),
        NO_MATCH("No Match",          "❌")
    }

    data class MatchResult(
        /** Sigmoid-calibrated similarity for this pair — 0.0 to 100.0. */
        val faceSimilarityScore: Float,
        val matchStatus: MatchStatus,
        val isMatch: Boolean
    )

    /** Map raw cosine in [0, 1] to a calibrated score in [0, 100]. */
    private fun sigmoidScore(rawCosine: Double): Float {
        val score = 1.0 / (1.0 + exp(-SIG_K * (rawCosine - SIG_MID))) * 100.0
        return score.toFloat()
    }

    fun compare(emb1: FloatArray, emb2: FloatArray): MatchResult {
        require(emb1.size == emb2.size) {
            "Embedding size mismatch: ${emb1.size} vs ${emb2.size}"
        }

        var dot = 0.0
        var norm1 = 0.0
        var norm2 = 0.0
        for (i in emb1.indices) {
            val first = emb1[i].toDouble()
            val second = emb2[i].toDouble()
            require(first.isFinite() && second.isFinite()) { "Embedding values must be finite" }
            dot += first * second
            norm1 += first * first
            norm2 += second * second
        }
        require(norm1 > 1e-12 && norm2 > 1e-12) { "Embeddings must have non-zero norm" }
        val rawCosine = (dot / kotlin.math.sqrt(norm1 * norm2)).coerceIn(0.0, 1.0)

        val faceSimilarityScore = Math.round(sigmoidScore(rawCosine) * 100f) / 100f

        val matchStatus = when {
            faceSimilarityScore >= THRESHOLD_MATCH    -> MatchStatus.MATCH
            faceSimilarityScore >= THRESHOLD_POSSIBLE -> MatchStatus.POSSIBLE_MATCH
            else                                      -> MatchStatus.NO_MATCH
        }

        return MatchResult(
            faceSimilarityScore = faceSimilarityScore,
            matchStatus         = matchStatus,
            isMatch             = matchStatus == MatchStatus.MATCH
        )
    }
}

