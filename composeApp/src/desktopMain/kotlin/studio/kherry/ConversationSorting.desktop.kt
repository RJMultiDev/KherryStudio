package studio.kherry

import java.text.Collator

private val titleRuns = Regex("[0-9]+|[^0-9]+")

internal actual fun conversationTitleComparator(): Comparator<String> {
    val collator = Collator.getInstance()
    val runs = mutableMapOf<String, List<String>>()
    return Comparator { first, second ->
        val leftParts = runs.getOrPut(first) { titleRuns.findAll(first).map { it.value }.toList() }
        val rightParts = runs.getOrPut(second) { titleRuns.findAll(second).map { it.value }.toList() }
        for (index in 0 until minOf(leftParts.size, rightParts.size)) {
            val left = leftParts[index]
            val right = rightParts[index]
            val leftIsNumber = left.first() in '0'..'9'
            val rightIsNumber = right.first() in '0'..'9'
            val comparison = when {
                leftIsNumber != rightIsNumber -> rightIsNumber.compareTo(leftIsNumber)
                leftIsNumber -> {
                    val leftNumber = left.trimStart('0')
                    val rightNumber = right.trimStart('0')
                    val byLength = leftNumber.length.compareTo(rightNumber.length)
                    if (byLength != 0) byLength else leftNumber.compareTo(rightNumber)
                }
                else -> collator.compare(left, right)
            }
            if (comparison != 0) return@Comparator comparison
        }
        leftParts.size.compareTo(rightParts.size)
    }
}
