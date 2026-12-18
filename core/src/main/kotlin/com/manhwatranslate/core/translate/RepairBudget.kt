package com.manhwatranslate.core.translate

import java.util.IdentityHashMap

/**
 * Counts the repair generations a page has already spent.
 *
 * [TranslationService] hands a page to the provider in batches of a few bubbles and runs those
 * batches in parallel, so a counter that lives for one call multiplies the budget by the number of
 * batches: a 30-line page on Balanced would pay 30 extra generations instead of the three the
 * setting promises. Entries are keyed by the context instance so two identical pages do not share
 * a count, and the map is small enough to clear wholesale when a long chapter leaves too many
 * behind. Every method is synchronized because the batches that spend the budget run at once.
 */
class RepairBudget {

    private val spent = IdentityHashMap<TranslationContext, Int>()

    @Synchronized
    fun remaining(page: TranslationContext, limit: Int): Int = (limit - (spent[page] ?: 0)).coerceAtLeast(0)

    @Synchronized
    fun record(page: TranslationContext, used: Int) {
        if (used <= 0) return
        spent[page] = (spent[page] ?: 0) + used
        if (spent.size > 64) spent.clear()
    }
}
