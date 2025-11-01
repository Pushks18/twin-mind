package com.example.twinmind.tools

data class StructuredSummary(
    val title: String = "",
    val summaryBullets: List<String> = emptyList(),
    val actionItems: List<String> = emptyList(),
    val keyPoints: List<String> = emptyList()
)

private enum class SummarySection { NONE, TITLE, SUMMARY, ACTIONS, KEYS }

/**
 * Parse a markdown-like LLM response into a structured summary. The parser is tolerant to
 * partially streamed content and falls back gracefully when sections are missing.
 */
fun parseStructuredSummary(markdown: String): StructuredSummary {
    if (markdown.isBlank()) return StructuredSummary()

    var current = SummarySection.NONE
    var title = ""
    val summary = mutableListOf<String>()
    val actions = mutableListOf<String>()
    val keys = mutableListOf<String>()

    markdown.lineSequence().forEach { raw ->
        val line = raw.trim()
        if (line.isEmpty()) return@forEach

        when {
            line.startsWith("Title:", ignoreCase = true) -> {
                current = SummarySection.TITLE
                title = line.substringAfter(":").trim().ifBlank { title }
            }

            line.equals("Summary:", ignoreCase = true) -> current = SummarySection.SUMMARY
            line.equals("Action Items:", ignoreCase = true) -> current = SummarySection.ACTIONS
            line.equals("Key Points:", ignoreCase = true) -> current = SummarySection.KEYS

            else -> when (current) {
                SummarySection.TITLE -> if (title.isBlank()) title = line else summary += line
                SummarySection.SUMMARY, SummarySection.NONE -> summary += normalizeBullet(line)
                SummarySection.ACTIONS -> actions += normalizeBullet(line)
                SummarySection.KEYS -> keys += normalizeBullet(line)
            }
        }
    }

    val cleanedTitle = title.ifBlank { summary.firstOrNull()?.take(80) ?: "Meeting Summary" }

    return StructuredSummary(
        title = cleanedTitle,
        summaryBullets = summary.filter { it.isNotBlank() },
        actionItems = actions.filter { it.isNotBlank() },
        keyPoints = keys.filter { it.isNotBlank() }
    )
}

private fun normalizeBullet(line: String): String {
    return line.removePrefix("- ")
        .removePrefix("* ")
        .replaceFirst(Regex("""^\d+[\.\)]\s*"""), "")
        .trim()
}
