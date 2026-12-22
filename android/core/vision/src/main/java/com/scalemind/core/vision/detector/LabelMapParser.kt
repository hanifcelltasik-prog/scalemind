package com.scalemind.core.vision.detector

object LabelMapParser {
    fun parse(rawText: String): List<String> {
        if (rawText.isBlank()) return emptyList()
        return rawText
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .toList()
    }

    fun labelFor(labels: List<String>, classId: Int): String {
        if (classId in labels.indices) {
            val candidate = labels[classId].trim()
            if (candidate.isNotEmpty() && candidate != "???") return candidate
        }
        return "class_$classId"
    }
}
