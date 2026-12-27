package dev.koft.veladl.data.prefs

fun splitDhtNodes(raw: String): List<String> =
    raw.lineSequence()
        .flatMap { it.split(',').asSequence() }
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
        .toList()

fun removeDhtNode(currentRaw: String, node: String): String {
    val target = node.trim()
    return splitDhtNodes(currentRaw)
        .filterNot { it == target }
        .joinToString(",")
}

fun mergeDhtNodes(currentRaw: String, rawInput: String): String {
    val additions = splitDhtNodes(rawInput)
    if (additions.isEmpty()) return splitDhtNodes(currentRaw).joinToString(",")
    return (splitDhtNodes(currentRaw) + additions).distinct().joinToString(",")
}

fun mergeCustomTrackers(current: List<String>, additions: List<String>): List<String> =
    (current + additions)
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()

fun removeCustomTrackers(current: List<String>, toRemove: Set<String>): List<String> =
    current.filterNot { it in toRemove }
