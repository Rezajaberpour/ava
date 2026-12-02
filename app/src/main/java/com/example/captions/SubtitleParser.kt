package com.example.captions

import java.util.Locale

data class SubtitleCue(
    val index: Int,
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val translatedText: String = "",
)

/**
 * SRT / WebVTT subtitle parser, formatter, and active-cue lookup
 * for WhisperHome & Cilla-Apps movie subtitle workflows.
 */
object SubtitleParser {

    private val timeLineRegex = Regex(
        """(\d{1,2}:)?(\d{1,2}):(\d{2})[,.](\d{1,3})\s*-->\s*(\d{1,2}:)?(\d{1,2}):(\d{2})[,.](\d{1,3})"""
    )
    private val htmlTagRegex = Regex("""<[^>]+>""")

    fun parse(rawContent: String): List<SubtitleCue> {
        if (rawContent.isBlank()) return emptyList()
        val normalized = rawContent
            .removePrefix("\uFEFF")
            .replace("\r\n", "\n")
            .replace('\r', '\n')

        val blocks = normalized.split(Regex("""\n\s*\n+"""))
        val cues = mutableListOf<SubtitleCue>()
        var seq = 1

        for (block in blocks) {
            val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.isEmpty()) continue
            if (lines.first().startsWith("WEBVTT", ignoreCase = true) ||
                lines.first().startsWith("NOTE", ignoreCase = true)
            ) {
                continue
            }

            val timeLineIdx = lines.indexOfFirst { timeLineRegex.containsMatchIn(it) }
            if (timeLineIdx == -1) continue

            val match = timeLineRegex.find(lines[timeLineIdx]) ?: continue
            val startMs = parseTimestampMs(
                hoursGroup = match.groupValues[1],
                minutesStr = match.groupValues[2],
                secondsStr = match.groupValues[3],
                millisStr = match.groupValues[4],
            )
            val endMs = parseTimestampMs(
                hoursGroup = match.groupValues[5],
                minutesStr = match.groupValues[6],
                secondsStr = match.groupValues[7],
                millisStr = match.groupValues[8],
            ).coerceAtLeast(startMs + 500L)

            val text = lines.drop(timeLineIdx + 1)
                .joinToString("\n")
                .replace(htmlTagRegex, "")
                .trim()
            if (text.isBlank()) continue

            cues.add(
                SubtitleCue(
                    index = seq++,
                    startMs = startMs,
                    endMs = endMs,
                    text = text,
                )
            )
        }
        return cues.sortedBy { it.startMs }
    }

    fun formatAsSrt(cues: List<SubtitleCue>): String {
        return cues.mapIndexed { idx, cue ->
            val body = cue.translatedText.ifBlank { cue.text }
            "${idx + 1}\n${formatSrtTime(cue.startMs)} --> ${formatSrtTime(cue.endMs)}\n$body"
        }.joinToString("\n\n")
    }

    fun findCueAt(cues: List<SubtitleCue>, positionMs: Long): SubtitleCue? {
        return cues.firstOrNull { positionMs in it.startMs..it.endMs }
    }

    private fun parseTimestampMs(
        hoursGroup: String,
        minutesStr: String,
        secondsStr: String,
        millisStr: String,
    ): Long {
        val hours = hoursGroup.trimEnd(':').toLongOrNull() ?: 0L
        val minutes = minutesStr.toLongOrNull() ?: 0L
        val seconds = secondsStr.toLongOrNull() ?: 0L
        val millis = millisStr.padEnd(3, '0').take(3).toLongOrNull() ?: 0L
        return ((hours * 3600L) + (minutes * 60L) + seconds) * 1000L + millis
    }

    fun formatSrtTime(ms: Long): String {
        val clamped = ms.coerceAtLeast(0L)
        val hours = clamped / 3_600_000L
        val minutes = (clamped % 3_600_000L) / 60_000L
        val seconds = (clamped % 60_000L) / 1000L
        val millis = clamped % 1000L
        return String.format(Locale.US, "%02d:%02d:%02d,%03d", hours, minutes, seconds, millis)
    }

    fun formatShortClock(ms: Long): String {
        val clamped = ms.coerceAtLeast(0L)
        val hours = clamped / 3_600_000L
        val minutes = (clamped % 3_600_000L) / 60_000L
        val seconds = (clamped % 60_000L) / 1000L
        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }
}
