package studio.kherry

import android.icu.text.Collator
import android.icu.text.RuleBasedCollator

internal actual fun conversationTitleComparator(): Comparator<String> {
    val collator = Collator.getInstance()
    (collator as? RuleBasedCollator)?.setNumericCollation(true)
    return Comparator { first, second -> collator.compare(first, second) }
}
