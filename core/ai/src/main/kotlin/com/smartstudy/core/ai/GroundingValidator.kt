package com.smartstudy.core.ai

import com.smartstudy.core.model.Citation
import com.smartstudy.core.model.GroundedClaim
import com.smartstudy.core.model.GroundedText
import com.smartstudy.core.model.SourceChunk
import com.smartstudy.core.model.SupportLevel

/**
 * ## The anti-hallucination gate
 *
 * Nothing AI-generated reaches the database or the screen without passing through here.
 *
 * The model is asked to return, per claim, the chunk ids it used and (optionally) a verbatim
 * quote. That output is **untrusted**: models in this space routinely invent chunk ids and
 * "quotes" that do not exist. So we verify rather than trust:
 *
 *  1. **Citation resolution** — an id that was not in the supplied context is dropped and
 *     counted as fabricated. The model cannot conjure a source that we never provided.
 *  2. **Quote verification** — a claimed verbatim quote must actually appear in the cited
 *     chunk (whitespace/case-normalized exact match, else a high lexical-overlap fallback).
 *     Verified quotes get real character offsets so the UI can highlight the source span.
 *  3. **Support classification** — each claim is labelled [SupportLevel] so the UI can show
 *     "found in page 4" versus "not found in your material".
 *  4. **Citation recovery** — a claim with no citations is checked against *all* supplied
 *     chunks; if it is strongly contained in one, that chunk is attached. This is bounded and
 *     conservative (high threshold) and prevents an otherwise-good note from being rejected
 *     over sloppy citation formatting.
 *  5. **Rejection policy** — [GroundingPolicy] decides when the whole generation is refused so
 *     the caller can retry with a stricter prompt instead of showing a low-trust result.
 *
 * ## What this deliberately does NOT do
 * The paraphrase similarity check is **lexical, not semantic**. "Mitochondria produce ATP" and
 * "the powerhouse of the cell generates energy currency" have low token overlap despite being
 * equivalent, so a genuinely faithful paraphrase can be scored [SupportLevel.PARTIAL].
 * That is the acceptable failure direction: we under-claim rather than over-claim. Semantic
 * entailment needs a separate NLI or LLM-judge step — see blueprint section 7 (post-MVP).
 * The heuristic is also **English-biased** (stopword list, plural stripping); the multilingual
 * path is to swap [LexicalSupport] for an embedding-similarity scorer with the same interface.
 */
object GroundingValidator {

    /** Tuning knobs. Keep every number here so thresholds are reviewable in one place. */
    data class GroundingPolicy(
        /** Minimum share of actionable claims for a generation to be accepted. */
        val minCoverage: Double = 0.6,
        /** Token-containment above which a claim counts as supported by a chunk. */
        val minParaphraseSupport: Double = 0.45,
        /** Below this, a claim has a citation but is not considered supported at all. */
        val partialSupportFloor: Double = 0.2,
        /** Containment above which a claimed quote is accepted despite not matching exactly. */
        val quoteFuzzySupport: Double = 0.9,
        /** Containment above which an uncited claim earns a recovered citation. */
        val citationRecoverySupport: Double = 0.75,
        /** Hard ceiling on unsupported claims, regardless of coverage. */
        val maxUnsupportedClaims: Int = 2,
        val minClaims: Int = 1,
    ) {
        init {
            require(minCoverage in 0.0..1.0)
            require(minParaphraseSupport in 0.0..1.0 && partialSupportFloor <= minParaphraseSupport)
            require(quoteFuzzySupport in 0.0..1.0 && citationRecoverySupport >= minParaphraseSupport)
            require(maxUnsupportedClaims >= 0 && minClaims >= 1)
        }

        companion object {
            val DEFAULT = GroundingPolicy()
            /** Used for the retry after a rejection: demand near-total grounding. */
            val STRICT = GroundingPolicy(
                minCoverage = 0.9,
                minParaphraseSupport = 0.6,
                citationRecoverySupport = 0.85,
                maxUnsupportedClaims = 0,
            )
        }
    }

    enum class RejectionReason {
        NO_CLAIMS,
        /** The model echoed instruction-like content from the source material. */
        INJECTION_IN_OUTPUT,
        COVERAGE_BELOW_FLOOR,
        TOO_MANY_UNSUPPORTED,
        /** Every citation pointed at a chunk that was never supplied. */
        ALL_CITATIONS_FABRICATED,
    }

    sealed interface ValidationOutcome {
        val text: GroundedText
        val fabricatedCitationCount: Int

        data class Accepted(
            override val text: GroundedText,
            override val fabricatedCitationCount: Int = 0,
            val recoveredCitationCount: Int = 0,
        ) : ValidationOutcome

        data class Rejected(
            override val text: GroundedText,
            val reason: RejectionReason,
            override val fabricatedCitationCount: Int = 0,
            val recoveredCitationCount: Int = 0,
            val diagnostic: String = "",
        ) : ValidationOutcome
    }

    fun validate(
        raw: RawGeneration,
        chunks: List<SourceChunk>,
        policy: GroundingPolicy = GroundingPolicy.DEFAULT,
    ): ValidationOutcome {
        val chunksById = chunks.associateBy { it.id.value }
        val nonEmptyRawClaims = raw.claims.filter { it.text.isNotBlank() }

        var fabricated = 0
        var recovered = 0
        var injectionDetected = false

        val claims = nonEmptyRawClaims.mapIndexed { index, rawClaim ->
            val built = buildClaim(rawClaim, index, chunksById, chunks, policy)
            fabricated += built.fabricatedCitations
            recovered += built.recoveredCitations
            if (built.injectionSuspected) injectionDetected = true
            built.claim
        }

        val actionable = claims.count { it.isActionable }
        val unsupported = claims.size - actionable
        val coverage = if (claims.isEmpty()) 0.0 else actionable.toDouble() / claims.size
        val text = GroundedText(
            claims = claims,
            coverage = coverage,
            requiresHumanReview = claims.any { !it.isActionable },
            provenance = raw.provenance,
        )

        val hadAnyCitation = nonEmptyRawClaims.any { it.citations.isNotEmpty() }
        val allCitationsFabricated = hadAnyCitation && claims.all { it.citations.isEmpty() } && recovered == 0

        val rejection = when {
            claims.size < policy.minClaims -> RejectionReason.NO_CLAIMS
            injectionDetected -> RejectionReason.INJECTION_IN_OUTPUT
            allCitationsFabricated -> RejectionReason.ALL_CITATIONS_FABRICATED
            coverage < policy.minCoverage -> RejectionReason.COVERAGE_BELOW_FLOOR
            unsupported > policy.maxUnsupportedClaims -> RejectionReason.TOO_MANY_UNSUPPORTED
            else -> null
        }

        return if (rejection == null) {
            ValidationOutcome.Accepted(text, fabricated, recovered)
        } else {
            ValidationOutcome.Rejected(
                text = text,
                reason = rejection,
                fabricatedCitationCount = fabricated,
                recoveredCitationCount = recovered,
                diagnostic = "coverage=${"%.2f".format(coverage)} claims=${claims.size} " +
                    "unsupported=$unsupported fabricated=$fabricated injection=$injectionDetected",
            )
        }
    }

    private class ClaimBuild(
        val claim: GroundedClaim,
        val fabricatedCitations: Int,
        val recoveredCitations: Int,
        val injectionSuspected: Boolean,
    )

    private fun buildClaim(
        raw: RawClaim,
        index: Int,
        chunksById: Map<String, SourceChunk>,
        allChunks: List<SourceChunk>,
        policy: GroundingPolicy,
    ): ClaimBuild {
        var fabricated = 0
        var recovered = 0
        var hasVerifiedQuote = false
        val citations = mutableListOf<Citation>()

        raw.citations.forEach { rawCitation ->
            val chunk = chunksById[rawCitation.chunkId]
            if (chunk == null) {
                fabricated++
                return@forEach
            }
            val quote = rawCitation.quote
            if (quote.isNullOrBlank()) {
                citations += Citation(chunkId = chunk.id, materialId = chunk.materialId, page = chunk.page)
            } else {
                when (val verification = verifyQuote(chunk.text, quote, policy)) {
                    null -> fabricated++ // claimed a verbatim quote the source does not contain
                    else -> {
                        if (verification.exact) hasVerifiedQuote = true
                        citations += Citation(
                            chunkId = chunk.id,
                            materialId = chunk.materialId,
                            page = chunk.page,
                            quote = quote,
                            charStart = verification.start,
                            charEnd = verification.end,
                        )
                    }
                }
            }
        }

        val injectionSuspected = ContentSafety.looksLikeInjection(raw.text)
        val bestSupportAgainstCited = bestSupport(raw.text, citations.mapNotNull { citation ->
            allChunks.firstOrNull { it.id == citation.chunkId }
        })

        var support: SupportLevel
        var confidence = raw.confidence.coerceIn(0.0, 1.0)

        if (injectionSuspected) {
            support = SupportLevel.UNSUPPORTED
            confidence = 0.0
        } else if (hasVerifiedQuote) {
            support = SupportLevel.VERIFIED_QUOTE
            confidence = maxOf(confidence, 0.95)
        } else if (citations.isNotEmpty()) {
            support = classify(bestSupportAgainstCited, policy)
            confidence = maxOf(confidence, bestSupportAgainstCited)
        } else {
            // Citation recovery: attach the best-matching supplied chunk, if the match is strong.
            val best = allChunks.maxByOrNull { LexicalSupport.support(raw.text, it.text) }
            val bestScore = best?.let { LexicalSupport.support(raw.text, it.text) } ?: 0.0
            if (best != null && bestScore >= policy.citationRecoverySupport) {
                citations += Citation(chunkId = best.id, materialId = best.materialId, page = best.page)
                recovered++
                support = SupportLevel.SUPPORTED_PARAPHRASE
                confidence = maxOf(confidence, bestScore)
            } else {
                support = SupportLevel.UNSUPPORTED
                confidence = 0.0
            }
        }

        return ClaimBuild(
            claim = GroundedClaim(
                id = raw.id.ifBlank { "c$index" },
                text = raw.text.trim(),
                citations = citations,
                support = support,
                confidence = confidence,
            ),
            fabricatedCitations = fabricated,
            recoveredCitations = recovered,
            injectionSuspected = injectionSuspected,
        )
    }

    private fun bestSupport(claimText: String, citedChunks: List<SourceChunk>): Double =
        citedChunks.maxOfOrNull { LexicalSupport.support(claimText, it.text) } ?: 0.0

    private fun classify(score: Double, policy: GroundingPolicy): SupportLevel = when {
        score >= policy.minParaphraseSupport -> SupportLevel.SUPPORTED_PARAPHRASE
        score >= policy.partialSupportFloor -> SupportLevel.PARTIAL
        else -> SupportLevel.UNSUPPORTED
    }

    /** Result of checking a claimed quote against source text. */
    data class QuoteVerification(
        val exact: Boolean,
        /** Character offsets into the *chunk* text; null for fuzzy matches. */
        val start: Int?,
        val end: Int?,
    )

    /**
     * Verifies a claimed verbatim quote.
     *
     * @return null when the quote cannot be found at all (a fabricated citation),
     *         otherwise a match marked exact (with offsets) or fuzzy (without).
     */
    fun verifyQuote(chunkText: String, quote: String, policy: GroundingPolicy): QuoteVerification? {
        val source = WhitespaceSquasher.of(chunkText)
        val needle = WhitespaceSquasher.of(quote).text.trim()
        if (needle.isEmpty()) return null

        val at = source.text.indexOf(needle)
        if (at >= 0) {
            val start = source.originalIndex(at)
            val end = source.originalIndex(at + needle.length - 1) + 1
            return QuoteVerification(exact = true, start = start, end = end)
        }

        // OCR text frequently differs by a word or two; accept high overlap without offsets.
        val support = LexicalSupport.support(needle, source.text)
        return if (support >= policy.quoteFuzzySupport) {
            QuoteVerification(exact = false, start = null, end = null)
        } else {
            null
        }
    }
}

/**
 * Case/whitespace-insensitive view of a string that can map a position back to the original
 * text, so verified quotes can be highlighted exactly in the source viewer.
 */
internal class WhitespaceSquasher private constructor(val text: String, private val indexMap: IntArray) {

    fun originalIndex(squashedIndex: Int): Int = indexMap[squashedIndex.coerceIn(0, indexMap.lastIndex)]

    companion object {
        fun of(raw: String): WhitespaceSquasher {
            val out = StringBuilder(raw.length)
            val map = ArrayList<Int>(raw.length)
            var previousWasSpace = true
            raw.forEachIndexed { index, char ->
                val isSpace = char.isWhitespace()
                if (isSpace && previousWasSpace) return@forEachIndexed
                out.append(if (isSpace) ' ' else char.lowercaseChar())
                map.add(index)
                previousWasSpace = isSpace
            }
            // Trailing space produced by a newline at end-of-text carries no information.
            if (out.isNotEmpty() && out.last() == ' ') {
                out.deleteCharAt(out.length - 1)
                map.removeAt(map.size - 1)
            }
            return WhitespaceSquasher(out.toString(), map.toIntArray())
        }
    }
}

/**
 * Lexical support scorer: what share of the claim's *content words* appear in the source.
 *
 * Containment (not Jaccard) is the right shape here: long source chunks should not be
 * penalised for containing more words than the claim.
 *
 * English-biased on purpose (documented limitation, see [GroundingValidator]).
 */
internal object LexicalSupport {

    /** Deliberately short: function words only, so domain vocabulary is never dropped. */
    private val STOPWORDS = setOf(
        "a", "an", "the", "and", "or", "but", "if", "then", "than", "that", "this", "these",
        "those", "is", "are", "was", "were", "be", "been", "being", "am", "do", "does", "did",
        "of", "to", "in", "on", "at", "by", "for", "with", "from", "as", "into", "about",
        "it", "its", "they", "them", "their", "we", "our", "you", "your", "he", "she", "his",
        "her", "i", "my", "me", "not", "no", "can", "could", "should", "would", "may", "might",
        "will", "shall", "has", "have", "had", "there", "here", "which", "who", "whom", "when",
        "where", "why", "how", "also", "such", "so", "very", "more", "most", "some", "any",
    )

    fun contentTokens(text: String): Set<String> =
        text.lowercase()
            .split(Regex("[^\\p{L}\\p{N}']+"))
            .asSequence()
            .map { it.trim('\'') }
            .filter { it.length >= 2 && it !in STOPWORDS && it.any { c -> c.isLetterOrDigit() } }
            .map { singularize(it) }
            .toSet()

    fun support(claim: String, source: String): Double {
        val claimTokens = contentTokens(claim)
        if (claimTokens.isEmpty()) return 0.0
        val sourceTokens = contentTokens(source)
        if (sourceTokens.isEmpty()) return 0.0
        val hits = claimTokens.count { it in sourceTokens }
        return hits.toDouble() / claimTokens.size
    }

    private fun singularize(token: String): String = when {
        token.length > 4 && token.endsWith("ies") -> token.dropLast(3) + "y"
        token.length > 3 && token.endsWith("s") && !token.endsWith("ss") -> token.dropLast(1)
        else -> token
    }
}
