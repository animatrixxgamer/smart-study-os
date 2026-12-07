package com.smartstudy.server.question

import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import kotlinx.serialization.Serializable

@Serializable data class CountryDto(val code: String, val name: String)
@Serializable data class ExamDto(val id: String, val countryCode: String, val name: String, val board: String)
@Serializable data class QuestionOptionDto(val id: String, val text: String)
@Serializable data class QuestionDto(
    val id: String,
    val countryCode: String,
    val exam: String,
    val board: String,
    val subject: String,
    val year: Int,
    val text: String,
    val options: List<QuestionOptionDto>,
    val topic: String,
    val difficulty: String,
)

object QuestionBank {
    val countries = listOf(
        CountryDto("NG", "Nigeria"), CountryDto("GB", "United Kingdom"),
        CountryDto("US", "United States"), CountryDto("GH", "Ghana"),
        CountryDto("KE", "Kenya"), CountryDto("ZA", "South Africa"),
        CountryDto("IN", "India"), CountryDto("AU", "Australia"),
    )
    val exams = listOf(
        ExamDto("JAMB", "NG", "JAMB UTME", "JAMB"),
        ExamDto("WAEC", "NG", "WAEC SSCE", "WAEC"),
        ExamDto("NECO", "NG", "NECO SSCE", "NECO"),
        ExamDto("GCSE", "GB", "GCSE", "AQA"),
        ExamDto("IGCSE", "GB", "IGCSE", "Cambridge"),
        ExamDto("SAT", "US", "SAT", "College Board"),
        ExamDto("WASSCE", "GH", "WASSCE", "WAEC"),
        ExamDto("KCSE", "KE", "KCSE", "KNEC"),
        ExamDto("NSC", "ZA", "NSC", "DBE"),
        ExamDto("CBSE", "IN", "CBSE", "CBSE"),
        ExamDto("HSC", "AU", "HSC", "NESA"),
    )
    val questions = listOf(
        QuestionDto("jamb-math-2023-001", "NG", "JAMB", "JAMB", "mathematics", 2023, "Simplify: 2log 3 + log 27 - log 9.", listOf(QuestionOptionDto("a", "log 3"), QuestionOptionDto("b", "log 9"), QuestionOptionDto("c", "log 27"), QuestionOptionDto("d", "log 81")), "Logarithms", "MIXED"),
        QuestionDto("sat-math-2023-001", "US", "SAT", "College Board", "mathematics", 2023, "If 2x + 3 = 15, what is x?", listOf(QuestionOptionDto("a", "4"), QuestionOptionDto("b", "5"), QuestionOptionDto("c", "6"), QuestionOptionDto("d", "7")), "Algebra", "MIXED"),
        QuestionDto("gcse-math-2023-001", "GB", "GCSE", "AQA", "mathematics", 2023, "Solve: 3x - 7 = 11.", listOf(QuestionOptionDto("a", "4"), QuestionOptionDto("b", "5"), QuestionOptionDto("c", "6"), QuestionOptionDto("d", "7")), "Algebra", "MIXED"),
    )
}

fun Route.questionBankRoutes() {
    get("/v1/countries") { call.respond(QuestionBank.countries) }
    get("/v1/exams") {
        val country = call.request.queryParameters["country"]
        val list = if (country.isNullOrBlank()) QuestionBank.exams else QuestionBank.exams.filter { it.countryCode == country }
        call.respond(list)
    }
    get("/v1/questions") {
        val country = call.request.queryParameters["country"]
        val exam = call.request.queryParameters["exam"]
        val subject = call.request.queryParameters["subject"]
        val filtered = QuestionBank.questions.filter { q ->
            (country.isNullOrBlank() || q.countryCode == country) &&
                (exam.isNullOrBlank() || q.exam == exam) &&
                (subject.isNullOrBlank() || q.subject == subject)
        }
        call.respond(filtered)
    }
}