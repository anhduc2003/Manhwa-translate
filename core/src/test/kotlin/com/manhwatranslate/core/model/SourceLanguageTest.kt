package com.manhwatranslate.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * Auto mode has to name a Spanish raw correctly: the language it chooses reaches the model's
 * prompt and the free endpoints' `sl`, so a wrong guess translates from the wrong language.
 */
class SourceLanguageTest {

    @Test
    fun `a one-word Spanish shout is recognised by its own marks`() {
        assertEquals(SourceLanguage.SPANISH, SourceLanguage.sniffLatin(listOf("¿QUÉ?")))
        assertEquals(SourceLanguage.SPANISH, SourceLanguage.sniffLatin(listOf("¡AY, DIOS MÍO!")))
        assertEquals(SourceLanguage.SPANISH, SourceLanguage.sniffLatin(listOf("¡NO!")))
    }

    @Test
    fun `a short all-caps Spanish line is recognised without inverted marks`() {
        assertEquals(SourceLanguage.SPANISH, SourceLanguage.sniffLatin(listOf("AÚN NO ESTÁ DECIDIDO~")))
        assertEquals(SourceLanguage.SPANISH, SourceLanguage.sniffLatin(listOf("ENTONCES SÍ SE VA.")))
        assertEquals(SourceLanguage.SPANISH, SourceLanguage.sniffLatin(listOf("AHORA VEN AQUÍ.")))
        assertEquals(SourceLanguage.SPANISH, SourceLanguage.sniffLatin(listOf("CLUB DE VOLEIBOL.")))
        assertEquals(SourceLanguage.SPANISH, SourceLanguage.sniffLatin(listOf("OIGA.")))
        assertEquals(SourceLanguage.SPANISH, SourceLanguage.sniffLatin(listOf("CONTINUARÁ...")))
        // "les" is an ordinary Spanish pronoun; it must not read as French on its own.
        assertEquals(SourceLanguage.SPANISH, SourceLanguage.sniffLatin(listOf("LES DIJE QUE NO.")))
    }

    @Test
    fun `a real Spanish page is read as Spanish`() {
        val page = listOf(
            "GENIO DEL TAEKWONDO QUE ARRASÓ EN LOS TORNEOS JUVENILES.",
            "GRACIAS A SU APARIENCIA, TAN DESTACADA COMO SU HABILIDAD,",
            "ERA LA ESTRELLA EN ASCENSO DEL TAEKWONDO COREANO.",
            "QUIÉN DIRIA QUE",
            "ELLA CAERÍA EN UN BAJÓN...",
        )
        assertEquals(SourceLanguage.SPANISH, SourceLanguage.sniffLatin(page))
    }

    @Test
    fun `Portuguese, French and Indonesian pages keep their own language`() {
        assertEquals(
            SourceLanguage.PORTUGUESE,
            SourceLanguage.sniffLatin(
                listOf(
                    "Eu não sei o que fazer, mas você pode ir com ele",
                    "Não fale assim comigo, obrigado",
                ),
            ),
        )
        assertEquals(
            SourceLanguage.FRENCH,
            SourceLanguage.sniffLatin(
                listOf("Je ne sais pas quoi faire, mais je vais y aller", "Vous êtes toujours là"),
            ),
        )
        assertEquals(
            SourceLanguage.INDONESIAN,
            SourceLanguage.sniffLatin(
                listOf("Aku tidak tahu apa yang harus dilakukan, tapi kamu bisa pergi dengan dia"),
            ),
        )
    }

    @Test
    fun `an English page stays English`() {
        assertEquals(
            SourceLanguage.ENGLISH,
            SourceLanguage.sniffLatin(
                listOf("I don't know what to do, but you can go with him", "Wait, what is this?"),
            ),
        )
        assertEquals(SourceLanguage.ENGLISH, SourceLanguage.sniffLatin(listOf("THE LA LAKERS")))
    }

    @Test
    fun `the page script still decides before the words`() {
        assertEquals(SourceLanguage.KOREAN, SourceLanguage.forPage(SourceScript.KOREAN, listOf("안녕")))
        assertEquals(SourceLanguage.SPANISH, SourceLanguage.forPage(SourceScript.LATIN, listOf("¿QUÉ?")))
        assertEquals(SourceLanguage.SPANISH, SourceLanguage.detect(listOf("¿Qué pasa? el hombre dijo que la puerta está abierta")))
    }
}
