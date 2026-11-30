// language: Kotlin, file: Test.kt, target: Android 11+
package ru.bench.cdz

/** Старые модели оставлены для совместимости со вспомогательным кодом. */
data class Week(
    val id: String,
    val title: String,
    val start: String?,
    val end: String?
)

data class Test(
    val id: String,
    val title: String,
    val subject: String,
    val weekId: String,
    val status: String,
    val questionCount: Int = 0
)

data class Question(
    val id: String,
    val text: String,
    val type: String,
    val options: List<String> = emptyList(),
    val correctAnswer: String? = null
)

data class TestResult(
    val testId: String,
    val answers: Map<String, String>,
    val submitted: Boolean = false
)

/**
 * Задание из /api/family/mobile/v1/homeworks/short, для которого есть цифровой тест.
 */
data class HwItem(
    val id: String,
    val title: String,
    val subject: String,
    val date: String,
    val status: String,
    val isDone: Boolean,
    val materialUuid: String,
    val entryId: String,
    val url: String,
    val raw: String
) {
    val hasDigitalTest: Boolean get() = materialUuid.isNotBlank() || url.contains("challenge", true)
}
