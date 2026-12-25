package com.nagham.diagnostics

import java.security.MessageDigest

/** Stable SHA-256 identity for an error category and its complete detail/stack. */
object ErrorLogFingerprint {
    private val header = Regex("^\\[[^\\]]+\\] \\[([^\\]]+)\\](?: ?(.*))?$")
    private val marker = Regex("^\\[fp:([0-9a-f]{64})\\](?:\\s*)(.*)$")

    fun create(tag: String, detail: String): String {
        val normalized = detail.replace("\r\n", "\n")
            .lineSequence()
            .map { it.trim().replace(Regex("\\s+"), " ") }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
        val bytes = MessageDigest.getInstance("SHA-256")
            .digest("$tag\n$normalized".toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { it.toUByte().toString(16).padStart(2, '0') }
    }

    fun fromEntry(entry: String): String? {
        val lines = entry.trim().lines()
        val first = lines.firstOrNull() ?: return null
        val match = header.find(first) ?: return null
        val firstDetail = match.groupValues.getOrElse(2) { "" }
        marker.find(firstDetail)?.let { return it.groupValues[1] }
        lines.drop(1).firstOrNull()?.let { marker.find(it)?.let { found -> return found.groupValues[1] } }
        val detail = buildList {
            if (firstDetail.isNotBlank()) add(firstDetail)
            addAll(lines.drop(1))
        }.joinToString("\n")
        return create(match.groupValues[1], detail)
    }

    fun splitEntries(raw: String): List<String> =
        Regex("(?m)(?=^\\[\\d{4}-\\d{2}-\\d{2} )")
            .split(raw).map { it.trim() }.filter { it.isNotBlank() }

    fun newestDistinct(entries: List<String>): List<String> {
        val seen = HashSet<String>()
        return entries.asReversed().filter { entry ->
            seen.add(fromEntry(entry) ?: create("LEGACY", entry))
        }.asReversed()
    }
}
