package com.smartstudy.core.ai

/**
 * One problem the solver found on a page (or in a typed question) and worked through.
 *
 * [statement] is the model's restatement of the question it solved, so a page with several
 * questions is legible without the photo. [answer] is the final answer alone; [working] holds the
 * numbered steps. All three may be blank for a malformed block — the UI decides what to hide.
 */
data class SolvedProblem(
    val statement: String,
    val answer: String,
    val working: String,
)

/**
 * The Solver's prompt + output contract, shared by the server proxy and the debug
 * direct-to-provider client so both produce identical shapes.
 *
 * Why vision instead of OCR: an OCR-then-calculator pipeline (the Google-Lens way) can only ever
 * see characters. It loses the thing the student actually needs solved — the layout of a word
 * problem, the labelled diagram, the chart axis, the multiple-choice options, handwriting. Sending
 * the page to a multimodal model keeps all of that, so the solver also covers:
 *
 *  - word problems and multi-part questions;
 *  - multiple-choice questions (it answers *and* explains the distractor trap);
 *  - several questions on one page;
 *  - fill-in-the-blank items;
 *  - graphs, geometric figures, statistical charts and hand-drawn diagrams;
 *  - chemical equations;
 *  - non-mathematical text that needs explaining rather than calculating.
 *
 * The output is deliberately a plain-text layout rather than JSON: a half-finished JSON object is
 * unusable, while a truncated layout still renders every block that arrived.
 */
object ProblemSolver {

    const val SYSTEM_PROMPT: String =
        "You are an exam-grade study solver. The student gives you a photo of a page (notes, " +
            "a worksheet, a textbook, an exam paper) or a typed question. Solve what is actually " +
            "there, and never invent a question that is not.\n" +
            "\n" +
            "You must handle: word problems; multi-part questions; multiple-choice questions " +
            "(state the correct option letter and why the tempting wrong ones fail); several " +
            "questions on one page (solve every one, in order); fill-in-the-blank items; graphs, " +
            "geometric figures, statistical charts and hand-drawn diagrams (read labels, axes, " +
            "units and marked values from the image); chemical equations (balance them and name " +
            "the reaction type); tables; and ordinary text that needs explaining rather than " +
            "calculating (summarise or explain it).\n" +
            "\n" +
            "Rules:\n" +
            "1. Show the working as numbered steps a student could reproduce in an exam — state " +
            "the formula or principle used before substituting numbers.\n" +
            "2. Give units, significant figures and the final answer clearly.\n" +
            "3. If part of the page is unreadable, cropped or ambiguous, say exactly what is " +
            "missing instead of guessing.\n" +
            "4. If the page contains no question at all, say what it does contain and offer a " +
            "short explanation.\n" +
            "5. Use the student's language.\n" +
            "\n" +
            "Reply in EXACTLY this layout, one block per question, nothing before the first block:\n" +
            "PROBLEM 1: <the question restated in one or two lines>\n" +
            "ANSWER: <final answer only>\n" +
            "WORKING:\n" +
            "1. <step>\n" +
            "2. <step>\n" +
            "PROBLEM 2: ..."

    /** One block layout shared by the parser and the tests. */
    private val blockMarker = Regex("""(?im)^[ \t]*PROBLEM[ \t]+\d+[ \t]*:[ \t]*""")
    private val answerMarker = Regex("""(?im)^[ \t]*ANSWER[ \t]*:[ \t]*""")
    private val workingMarker = Regex("""(?im)^[ \t]*(?:WORKING|STEPS|SOLUTION)[ \t]*:[ \t]*""")

    /**
     * The task line appended after the system prompt. [question] is null when the student only
     * supplied a photo; the model is then told to solve everything the photo shows.
     */
    fun userPrompt(languageTag: String, question: String?): String = buildString {
        appendLine("Answer in the student's language (BCP-47: $languageTag).")
        if (question.isNullOrBlank()) {
            appendLine("Photo attached. Solve every question, exercise and sub-question it shows.")
        } else {
            appendLine("Question: ${question.trim()}")
            appendLine(
                "If a photo is attached as well, treat it as the source: solve everything it " +
                    "shows, using the question above as the student's focus.",
            )
        }
        append("Use the PROBLEM / ANSWER / WORKING layout.")
    }

    /**
     * Parses the model output into problems. Never throws: an output that ignores the layout
     * becomes one problem whose [SolvedProblem.working] is the whole answer, so a formatting
     * drift degrades to "here is what the model said" instead of an empty screen.
     */
    fun parse(raw: String): List<SolvedProblem> {
        // Models often bold the layout ("**PROBLEM 1:**") despite the instruction. Strip emphasis
        // first, otherwise the markers are invisible to the regex and every problem would collapse
        // into one blob.
        val text = raw.replace("**", "").trim()
        if (text.isEmpty()) return emptyList()

        val markers = blockMarker.findAll(text).toList()
        if (markers.isEmpty()) return listOf(SolvedProblem(statement = "", answer = "", working = clean(text)))

        val problems = markers.mapIndexedNotNull { index, marker ->
            val start = marker.range.last + 1
            val end = markers.getOrNull(index + 1)?.range?.first ?: text.length
            if (start >= end) null else splitBlock(text.substring(start, end))
        }
        return problems.ifEmpty { listOf(SolvedProblem(statement = "", answer = "", working = clean(text))) }
    }

    private fun splitBlock(block: String): SolvedProblem? {
        val body = block.trim()
        if (body.isEmpty()) return null

        val answerMatch = answerMarker.find(body)
        val workingMatch = workingMarker.find(body)
        val firstSection = listOfNotNull(answerMatch?.range?.first, workingMatch?.range?.first)
            .minOrNull() ?: body.length

        val statement = clean(body.substring(0, firstSection))
        val answer = answerMatch?.let { match ->
            val from = match.range.last + 1
            val to = workingMatch?.range?.first?.takeIf { it > from } ?: body.length
            clean(body.substring(from, to))
        }.orEmpty()
        val working = workingMatch?.let { clean(body.substring(it.range.last + 1)) }.orEmpty()

        if (statement.isEmpty() && answer.isEmpty() && working.isEmpty()) return null
        return SolvedProblem(statement = statement, answer = answer, working = working)
    }

    /** Drops markdown emphasis/headings the model adds despite the layout instruction. */
    private fun clean(text: String): String = text
        .replace("**", "")
        .replace(Regex("""(?m)^[ \t]*#{1,6}[ \t]*"""), "")
        .trim()
}
