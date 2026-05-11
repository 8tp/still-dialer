package dev.chuds.stilldialer.data

import org.junit.Assert.assertEquals
import org.junit.Test

class T9EncoderTest {
    @Test
    fun encodes_contact_names_to_t9_digits() {
        assertEquals("2539 26663", T9Encoder.encodeName("Alex Boone"))
        assertEquals("486837", T9Encoder.encodeName("Hunter"))
    }

    @Test
    fun ignores_apostrophes_hyphens_and_normalizes_latin_accents() {
        assertEquals("663455", T9Encoder.encodeName("O'Neill"))
        assertEquals("5626", T9Encoder.encodeName("Jo-An"))
        assertEquals("356343", T9Encoder.encodeName("Elodie"))
        assertEquals("5653", T9Encoder.encodeName("Jole"))
    }

    @Test
    fun skips_non_latin_letters_without_collapsing_words() {
        assertEquals("2539", T9Encoder.encodeName("Alex Иван"))
    }
}
