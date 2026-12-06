package com.smartstudy.app.data.region

/**
 * Countries and their national exams.
 *
 * The app ships to students who sit very different exams: WAEC/NECO/JAMB in Nigeria, WASSCE in
 * Ghana, KCSE in Kenya, NSC Matric in South Africa, CBSE/JEE/NEET in India, GCSE/A-Level in the
 * UK, SAT/AP in the US, and so on. The country is chosen at sign-up (or later in the account
 * sheet) and only drives *suggestions* — the exam countdown offers that country's papers, and
 * nothing is locked to a country.
 */
data class ExamBoard(val id: String, val name: String)

data class Country(
    val code: String,
    val name: String,
    val boards: List<ExamBoard>,
)

object Regions {

    private fun board(id: String, name: String) = ExamBoard(id, name)

    val COUNTRIES: List<Country> = listOf(
        Country(
            "NG", "Nigeria",
            listOf(
                board("waec", "WAEC (SSCE)"),
                board("neco", "NECO (SSCE)"),
                board("jamb", "JAMB (UTME)"),
                board("nabteb", "NABTEB"),
                board("post-utme", "Post-UTME"),
            ),
        ),
        Country(
            "GH", "Ghana",
            listOf(board("wassce", "WASSCE"), board("bece", "BECE")),
        ),
        Country(
            "KE", "Kenya",
            listOf(board("kcse", "KCSE"), board("kcpe", "KCPE")),
        ),
        Country(
            "ZA", "South Africa",
            listOf(board("nsc", "NSC Matric")),
        ),
        Country(
            "TZ", "Tanzania",
            listOf(board("csee", "NECTA CSEE"), board("acsee", "NECTA ACSEE")),
        ),
        Country(
            "UG", "Uganda",
            listOf(board("uce", "UCE"), board("uace", "UACE")),
        ),
        Country(
            "EG", "Egypt",
            listOf(board("thanaweya", "Thanaweya Amma")),
        ),
        Country(
            "IN", "India",
            listOf(board("cbse", "CBSE"), board("icse", "ICSE"), board("jee", "JEE"), board("neet", "NEET")),
        ),
        Country(
            "GB", "United Kingdom",
            listOf(board("gcse", "GCSE"), board("alevel", "A-Level")),
        ),
        Country(
            "US", "United States",
            listOf(board("sat", "SAT"), board("act", "ACT"), board("ap", "AP Exams")),
        ),
        Country(
            "CA", "Canada",
            listOf(board("diploma", "Provincial Diploma")),
        ),
        Country(
            "DE", "Germany",
            listOf(board("abitur", "Abitur")),
        ),
        Country(
            "FR", "France",
            listOf(board("bac", "Baccalauréat")),
        ),
        Country(
            "CN", "China",
            listOf(board("gaokao", "Gaokao")),
        ),
        Country(
            "BR", "Brazil",
            listOf(board("enem", "ENEM")),
        ),
        Country(
            "PK", "Pakistan",
            listOf(board("matric", "Matric"), board("fsc", "FSc")),
        ),
        Country("ZW", "Zimbabwe", listOf(board("zimsec", "ZIMSEC O-Level"))),
        Country("ZM", "Zambia", listOf(board("ecz", "ECZ Grade 12"))),
        Country("ET", "Ethiopia", listOf(board("esslce", "Grade 12 National Exam"))),
        Country("CM", "Cameroon", listOf(board("gce", "GCE O-Level"))),
        Country("MA", "Morocco", listOf(board("bac-maroc", "Baccalauréat"))),
        Country("TR", "Türkiye", listOf(board("tyt", "TYT (YKS)"))),
        Country("SA", "Saudi Arabia", listOf(board("qudurat", "Qudurat (GAT)"))),
        Country("AE", "United Arab Emirates", listOf(board("emsat", "EmSAT"))),
        Country("PH", "Philippines", listOf(board("upcat", "UPCAT"))),
        Country("ID", "Indonesia", listOf(board("utbk", "UTBK"))),
        Country("MY", "Malaysia", listOf(board("spm", "SPM"))),
        Country("SG", "Singapore", listOf(board("olevel-sg", "O-Level"))),
        Country("BD", "Bangladesh", listOf(board("ssc-bd", "SSC / HSC"))),
        Country("NP", "Nepal", listOf(board("see", "SEE"))),
        Country("JM", "Jamaica", listOf(board("csec", "CSEC"))),
        Country("AU", "Australia", listOf(board("atar", "ATAR state exams"))),
        Country("IE", "Ireland", listOf(board("leaving-cert", "Leaving Certificate"))),
        Country("RU", "Russia", listOf(board("ege", "ЕГЭ (EGE)"))),
        Country("JP", "Japan", listOf(board("common-test", "Common Test"))),
        Country("KR", "South Korea", listOf(board("suneung", "Suneung (CSAT)"))),
        Country("OTHER", "Other / not listed", emptyList()),
    )

    val DEFAULT: Country = COUNTRIES.first()

    fun byCode(code: String?): Country =
        COUNTRIES.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: DEFAULT

    fun board(country: Country, id: String?): ExamBoard? =
        country.boards.firstOrNull { it.id == id }
}

/** What the student picked: a country and (optionally) the paper they are sitting. */
data class RegionSelection(
    val country: Country,
    val board: ExamBoard?,
) {
    /** Names offered as one-tap suggestions when setting the exam countdown. */
    val examSuggestions: List<String> get() = country.boards.map { it.name }
}
