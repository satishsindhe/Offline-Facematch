package com.digilocker.facematch

import android.util.Log
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Stateless face comparison.
 *
 * faceSimilarityScore — sigmoid-calibrated cosine similarity [0, 100].
 *
 * Raw cosine from buffalo_sc (MobileFaceNet / ArcFace) embeddings:
 *   Genuine (same-person) pairs  : ~0.38 – 0.65
 *   Impostor (different person)  : ~0.05 – 0.32
 *
 * A sigmoid centred at the genuine/impostor boundary is applied:
 *   score = sigmoid(K * (rawCosine − MID)) * 100
 *   K = 15,  MID = 0.35
 *
 * Key calibration points:
 *   raw 0.44  ->  ~80 %   (Match boundary)
 *   raw 0.39  ->  ~65 %   (Possible Match boundary)
 *   raw 0.65  ->  ~98 %   (strong genuine pair)
 *   raw 0.20  ->   ~5 %   (clear impostor)
 *
 * Match tiers:
 *   >= 80 %  ->  Match
 *   65-79 %  ->  Possible Match
 *   <  65 %  ->  No Match
 */
object FaceMatcherHelper {

    private const val TAG = "FaceMatcherHelper"

    // Sigmoid calibration parameters — must stay in sync with Python matcher.py
    private const val SIG_MID = 0.35
    private const val SIG_K   = 15.0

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
        for (i in emb1.indices) dot += emb1[i].toDouble() * emb2[i].toDouble()
        val rawCosine = maxOf(0.0, minOf(1.0, dot))

        var sumSq = 0.0
        for (i in emb1.indices) {
            val diff = emb1[i].toDouble() - emb2[i].toDouble()
            sumSq += diff * diff
        }
        val euclideanDist = sqrt(sumSq)

        val faceSimilarityScore = Math.round(sigmoidScore(rawCosine) * 100f) / 100f

        val matchStatus = when {
            faceSimilarityScore >= THRESHOLD_MATCH    -> MatchStatus.MATCH
            faceSimilarityScore >= THRESHOLD_POSSIBLE -> MatchStatus.POSSIBLE_MATCH
            else                                      -> MatchStatus.NO_MATCH
        }

        Log.d(TAG, "face_comparison: " +
                "rawCosine=${"%.6f".format(rawCosine)} " +
                "euclideanDist=${"%.6f".format(euclideanDist)} " +
                "faceSimilarityScore=$faceSimilarityScore% " +
                "matchStatus=${matchStatus.label} " +
                "sig_mid=$SIG_MID sig_k=$SIG_K " +
                "threshold_match=${THRESHOLD_MATCH.toInt()}% " +
                "threshold_possible=${THRESHOLD_POSSIBLE.toInt()}%"
        )

        return MatchResult(
            faceSimilarityScore = faceSimilarityScore,
            matchStatus         = matchStatus,
            isMatch             = matchStatus == MatchStatus.MATCH
        )
    }
}

