package com.manhwatranslate.translate

/**
 * Every backend throws the same exception type as the core prompt parser, so a caller can catch
 * one class; the class itself lives in `:core` with the rest of the retry policy.
 */
typealias TranslationException = com.manhwatranslate.core.translate.TranslationException
