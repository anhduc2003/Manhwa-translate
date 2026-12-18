package com.manhwatranslate.data

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class AppSignatureTest {

    @Test
    fun `a certificate is named the way keytool prints it`() {
        // SHA-256 of the ASCII bytes "abc", the value every fingerprint tool prints for it: the
        // reader compares this against the digest in the release notes.
        val expected = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        assertEquals(expected, AppSignature.fingerprint("abc".toByteArray()))
    }
}
