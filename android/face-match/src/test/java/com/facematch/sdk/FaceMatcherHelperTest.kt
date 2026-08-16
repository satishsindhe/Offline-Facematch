package com.facematch.sdk

import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FaceMatcherHelperTest {
    private fun pairAtCosine(cosine: Float): Pair<FloatArray, FloatArray> {
        val sine = sqrt(1f - cosine * cosine)
        return floatArrayOf(1f, 0f) to floatArrayOf(cosine, sine)
    }

    @Test
    fun `long age gap lower genuine range receives strong match score`() {
        val (first, second) = pairAtCosine(0.375f)
        val result = FaceMatcherHelper.compare(first, second)

        assertTrue(result.faceSimilarityScore >= 85f)
        assertEquals(FaceMatcherHelper.MatchStatus.MATCH, result.matchStatus)
    }

    @Test
    fun `upper documented impostor range remains below possible match`() {
        val (first, second) = pairAtCosine(0.32f)
        val result = FaceMatcherHelper.compare(first, second)

        assertTrue(result.faceSimilarityScore < 65f)
        assertFalse(result.isMatch)
    }

    @Test
    fun `comparison normalizes caller supplied embeddings`() {
        val result = FaceMatcherHelper.compare(
            floatArrayOf(2f, 0f),
            floatArrayOf(3f, 0f)
        )

        assertTrue(result.faceSimilarityScore > 99f)
        assertTrue(result.isMatch)
    }
}
