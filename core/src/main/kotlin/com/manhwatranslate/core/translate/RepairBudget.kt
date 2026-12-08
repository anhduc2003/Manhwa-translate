package com.manhwatranslate.core.translate

import java.util.WeakHashMap

/**
 * Counts the repair generations a page has already spent.
 *
 * [TranslationService] hands a page to the provider in batches of a few bubbles, so a counter that
 * lives for one call multiplies the budget by the number of batches: a 30-line page on Balanced
 * would pay 30 extra generations instead of the three the setting promises. Weak keys let a page's
 * entry disappear once the service drops the context.
 */
class RepairBudget {

    private val spent = WeakHashMap<TranslationContext, Int>()

    fun remaining(page: TranslationContext, limit: Int): Int = (limit - (spent[page] ?: 0)).coerceAtLeast(0)

    fun record(page: TranslationContext, used: Int) {
        if (used <= 0) return
        spent[page] = (spent[page] ?: 0) + used
    }
}
