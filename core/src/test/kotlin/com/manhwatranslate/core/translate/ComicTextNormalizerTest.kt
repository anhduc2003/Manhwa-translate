package com.manhwatranslate.core.translate

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ComicTextNormalizerTest {

    @Test
    fun `all-caps lettering with OCR glitches becomes sentence case`() {
        assertEquals(
            "This is not about college life or anything like that anymore",
            ComicTextNormalizer.normalize("ThIS IS Not About GOLLEGE LIFE oR AnYTHING LIKE THAT ANYMORE"),
        )
        assertEquals("This crazy bitch", ComicTextNormalizer.normalize("ThIS CRAZY BITCH"))
        assertEquals("This", ComicTextNormalizer.normalize("THIS"))
    }

    @Test
    fun `missing apostrophes are restored`() {
        assertEquals(
            "It's my life that's on the line here!",
            ComicTextNormalizer.normalize("ItS MY LIFE THATS ON THE LINE HEREJ"),
        )
        assertEquals("That's what I'm saying", ComicTextNormalizer.normalize("THATS WHAT IM SAYING"))
        assertEquals("You're not wearing it", ComicTextNormalizer.normalize("YOURE NOT WEARING IT"))
        assertEquals("Its color is red", ComicTextNormalizer.normalize("ITS COLOR IS RED"))
    }

    @Test
    fun `a lowercase l read for I before a contraction is repaired`() {
        assertEquals("I'm not wearing it.", ComicTextNormalizer.normalize("ľ'm not wearing it."))
        assertEquals("I've seen it.", ComicTextNormalizer.normalize("l've seen it."))
    }

    @Test
    fun `a trailing J read for an exclamation mark is repaired on a long line`() {
        assertEquals(
            "It's my life that's on the line here!",
            ComicTextNormalizer.normalize("IT'S MY LIFE THAT'S ON THE LINE HEREJ"),
        )
        // A short name is not turned into a shout.
        assertEquals("RAJ", ComicTextNormalizer.normalize("RAJ"))
    }

    @Test
    fun `ordinary mixed-case dialogue and CJK are left alone`() {
        assertEquals(
            "Kim Sujin Did you like it yesterday?",
            ComicTextNormalizer.normalize("Kim Sujin Did you like it yesterday?"),
        )
        assertEquals("안녕하세요", ComicTextNormalizer.normalize("안녕하세요"))
        assertEquals("OK!", ComicTextNormalizer.normalize("OK!"))
    }

    @Test
    fun `hyphenated line wraps are rejoined`() {
        assertEquals("Careful", ComicTextNormalizer.normalize("Care-\nful"))
    }

    @Test
    fun `a digit one or a bar read for the pronoun I is repaired`() {
        assertEquals("I was no longer a virgin", ComicTextNormalizer.normalize("1 WAS No LONGER A VIRGIN"))
        assertEquals("I ran into those three people", ComicTextNormalizer.normalize("1 RAN INTO THOSE THREE PEOPLE"))
        assertEquals("Shut up before I go and make a scene!", ComicTextNormalizer.normalize("Shut up before | g0 and make a scenel"))
        assertEquals("But I can understand why", ComicTextNormalizer.normalize("But | can understand why"))
    }

    @Test
    fun `glued I words and zero-for-o words are repaired`() {
        assertEquals(
            "I still can't believe that it really happened though?",
            ComicTextNormalizer.normalize("IStill Can't BELIEVE That IT REaLLY Happened THoUGH_?"),
        )
        assertEquals("I think I had my first time last night", ComicTextNormalizer.normalize("IThINk I HaD MY FIRST TIME LaST NiGht"))
        assertEquals("I even went as far as to buy stockings", ComicTextNormalizer.normalize("Ieven went as far as to buy stockings"))
        assertEquals("This is just sex", ComicTextNormalizer.normalize("1 THIS IS JUST SEX"))
        assertEquals("So cute.", ComicTextNormalizer.normalize("S0 CUTE."))
        assertEquals("I suddenly feel anxious", ComicTextNormalizer.normalize("I suddenly feel anxious"))
    }

    @Test
    fun `common OCR word misreads are repaired`() {
        assertEquals("After entering college,", ComicTextNormalizer.normalize("AFTER ENTERING (OLLEGE,"))
        assertEquals("This is not about college life", ComicTextNormalizer.normalize("ThIS IS Not About GOLLEGE LIFE"))
        assertEquals("Even The Way He SpEaks Is Kind Of Girlish", ComicTextNormalizer.normalize("Fven The Way He SpEaks (5 Kinv Of Girlish"))
        assertEquals("It Felt Particularly Good, Right?", ComicTextNormalizer.normalize("It Felt Particularly Goov, Right?"))
        assertEquals("Listen I think I had my first time last night", ComicTextNormalizer.normalize("Lisł IThINk I HaD MY FIRST TIME LaST NiGht"))
        assertEquals("How on earth did things end up like this?", ComicTextNormalizer.normalize("HOW ON EARTH Div things ENd UP LIKE ThIS. ?"))
    }

    @Test
    fun `US in a pronoun position is lowercased`() {
        assertEquals("You Said You'll Play With us", ComicTextNormalizer.normalize("You Said Youll Play With US"))
        assertEquals("The US government", ComicTextNormalizer.normalize("The US government"))
    }

    @Test
    fun `a mostly uppercase line with lowercase glitches is still normalized`() {
        assertEquals("Get yourself together!!", ComicTextNormalizer.normalize("GeT Yourself TOGETHER!!"))
        assertEquals("I think I vaguely remember something.", ComicTextNormalizer.normalize("I THINK I VAGUELY REMEMBER Something."))
        assertEquals("It wasn't this bad when we first met though", ComicTextNormalizer.normalize("It Wasn't This BaD When WE FiRST MET ThouGh"))
    }

    @Test
    fun `prompt normalization keeps the source lettering and names`() {
        assertEquals("BUT SUJIN;", ComicTextNormalizer.normalize("BUT SUJIN;", sentenceCase = false))
        assertEquals("I'm not wearing it.", ComicTextNormalizer.normalize("ľ'm not wearing it.", sentenceCase = false))
        assertEquals("DON'T SEE WHY I CAN'T DO THE SAME.", ComicTextNormalizer.normalize("DONT SEE WHY | CANT DO THE SAME.", sentenceCase = false))
    }

    @Test
    fun `a Polish stroke read for t on English lettering is repaired`() {
        assertEquals(
            "Let's go to that cafe",
            ComicTextNormalizer.normalize("Leł's g0 ło łhał cafe", sentenceCase = false),
        )
        assertEquals(
            "What should we film first? What do you usually watch?",
            ComicTextNormalizer.normalize("Whał should we film firsł? What do you usually wałch?", sentenceCase = false),
        )
        assertEquals(
            "Should we just go all out and start with it?",
            ComicTextNormalizer.normalize("Should we just go all ouł and słart wiłh it?", sentenceCase = false),
        )
        assertEquals("If you change your mind later", ComicTextNormalizer.normalize("If you change your mind łałer", sentenceCase = false))
        assertEquals("Łódź", ComicTextNormalizer.normalize("Łódź", sentenceCase = false))
    }

    @Test
    fun `OCR glitches on small artwork lettering are repaired`() {
        assertEquals("What the heck is this?", ComicTextNormalizer.normalize("What #e hezk is His.?"))
        assertEquals("Why are they laughing...?", ComicTextNormalizer.normalize("Why are Hey laughing-?"))
        assertEquals(
            "Dad said that I have to talk like this, though",
            ComicTextNormalizer.normalize("Dad Saiv That Ihave TO TALK LIKE This; ThouGH"),
        )
    }
}
