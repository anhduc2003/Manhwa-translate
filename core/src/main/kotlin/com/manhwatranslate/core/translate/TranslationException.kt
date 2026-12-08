package com.manhwatranslate.core.translate

/**
 * A translation backend failed. [transient] marks the failures worth retrying: a timeout or a
 * connection reset may pass on the next try, while a bad key, a spent quota or a 404 will fail
 * exactly the same way and should go straight to the backup provider.
 */
class TranslationException(
    message: String,
    cause: Throwable? = null,
    transient: Boolean = false,
) : TranslationFailure(message, cause, transient)
