package com.readmaster.app.data.translation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslationServiceTest {

    @Test
    fun inferCandidateStem_handlesPluralsAndVerbSuffixes() {
        assertEquals("household", TranslationService.inferCandidateStem("households"))
        assertEquals("study", TranslationService.inferCandidateStem("studies"))
        assertEquals("abandon", TranslationService.inferCandidateStem("abandoned"))
        assertEquals("encourage", TranslationService.inferCandidateStem("encourages"))
        assertEquals("batch", TranslationService.inferCandidateStem("batches"))
        assertEquals("quick", TranslationService.inferCandidateStem("quickly"))
        assertEquals("", TranslationService.inferCandidateStem("cat"))
    }

    @Test
    fun mergeDictData_enrichesMissingFieldsFromStemFallback() {
        val primary = TranslationService.DictData(
            definition = "Collectively, all persons living in a house.",
            phonetic = "",
            partOfSpeech = "noun",
            examples = emptyList(),
            synonyms = emptyList(),
            antonyms = emptyList()
        )
        val stem = TranslationService.DictData(
            definition = "A house and its occupants.",
            phonetic = "/ˈhaʊshəʊld/",
            partOfSpeech = "noun",
            examples = listOf("a household name", "the whole household was asleep"),
            synonyms = listOf("family", "home", "domestic"),
            antonyms = listOf("stranger")
        )

        val merged = TranslationService.mergeDictData(primary, stem)
        assertNotNull(merged)
        assertEquals("Collectively, all persons living in a house.", merged!!.definition)
        assertEquals("/ˈhaʊshəʊld/", merged.phonetic)
        assertEquals(2, merged.examples.size)
        assertTrue(merged.synonyms.containsAll(listOf("family", "home", "domestic")))
        assertEquals(listOf("stranger"), merged.antonyms)
    }
}
