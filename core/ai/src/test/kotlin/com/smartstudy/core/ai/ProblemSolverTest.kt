package com.smartstudy.core.ai

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * The solver's output contract is what turns a model reply into the UI's problem cards, so the
 * tests cover the shapes a real reply actually takes: several problems, missing markers,
 * markdown noise, and a truncated layout.
 */
class ProblemSolverTest {

    @Test
    fun `parses several problems in order with answers and working`() {
        val raw = """
            PROBLEM 1: Solve 2x + 3 = 11
            ANSWER: x = 4
            WORKING:
            1. Subtract 3: 2x = 8
            2. Divide by 2: x = 4
            PROBLEM 2: A car travels 120 km in 2 hours. Find its speed.
            ANSWER: 60 km/h
            WORKING:
            1. speed = distance / time
            2. 120 / 2 = 60
        """.trimIndent()

        val problems = ProblemSolver.parse(raw)

        assertThat(problems).hasSize(2)
        assertThat(problems[0].statement).isEqualTo("Solve 2x + 3 = 11")
        assertThat(problems[0].answer).isEqualTo("x = 4")
        assertThat(problems[0].working).contains("Divide by 2")
        assertThat(problems[1].statement).contains("car travels")
        assertThat(problems[1].answer).isEqualTo("60 km/h")
    }

    @Test
    fun `keeps everything as working when the model ignores the layout`() {
        val raw = "The limit is 3/7. Divide numerator and denominator by x^6."

        val problems = ProblemSolver.parse(raw)

        assertThat(problems).hasSize(1)
        assertThat(problems[0].working).isEqualTo(raw)
        assertThat(problems[0].answer).isEmpty()
    }

    @Test
    fun `keeps a multi-line answer whole`() {
        val raw = """
            PROBLEM 1: Balance the equation
            ANSWER:
            CH4 + 2O2 -> CO2 + 2H2O
            combustion
            WORKING:
            1. Carbon is already balanced
        """.trimIndent()

        val problems = ProblemSolver.parse(raw)

        assertThat(problems).hasSize(1)
        assertThat(problems[0].answer).isEqualTo("CH4 + 2O2 -> CO2 + 2H2O\ncombustion")
        assertThat(problems[0].working).contains("Carbon")
    }

    @Test
    fun `strips markdown emphasis the prompt forbids`() {
        val raw = """
            **PROBLEM 1:** Explain photosynthesis
            **ANSWER:** Plants convert light into glucose.
            **WORKING:**
            1. Light is absorbed
        """.trimIndent()

        val problems = ProblemSolver.parse(raw)

        assertThat(problems).hasSize(1)
        assertThat(problems[0].statement).isEqualTo("Explain photosynthesis")
        assertThat(problems[0].answer).isEqualTo("Plants convert light into glucose.")
    }

    @Test
    fun `empty output yields no problems`() {
        assertThat(ProblemSolver.parse("   ")).isEmpty()
    }

    @Test
    fun `prompt states the language and asks for every question when only a photo is given`() {
        val prompt = ProblemSolver.userPrompt("en-NG", null)

        assertThat(prompt).contains("en-NG")
        assertThat(prompt).contains("Solve every question")
    }
}
