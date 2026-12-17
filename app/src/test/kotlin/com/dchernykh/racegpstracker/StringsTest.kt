package com.dchernykh.racegpstracker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** Every string the rider reads exists in English, Russian and Kazakh (constitution, principle VI). */
class StringsTest {
    private fun strings(folder: String): Map<String, String> {
        val document =
            DocumentBuilderFactory
                .newInstance()
                .newDocumentBuilder()
                .parse(File("src/main/res/$folder/strings.xml"))
        val strings = document.getElementsByTagName("string")
        return (0 until strings.length).associate {
            val string = strings.item(it)
            string.attributes.getNamedItem("name").nodeValue to string.textContent
        }
    }

    private fun names(folder: String) = strings(folder).keys

    @Test
    fun everyStringIsInTheThreeLanguages() {
        val english = names("values")
        assertEquals(english, names("values-ru"))
        assertEquals(english, names("values-kk"))
    }

    @Test
    fun anAnswerLostLeadsBackToThePagesButtonAsARefusedLinkDoes() {
        // A code is good once, and one exchange clears the sign-in's pair: the same link cannot work again (R6).
        val quoted = Regex("[\u00ab\u201c][^\u00bb\u201d]+[\u00bb\u201d]")
        for (folder in listOf("values", "values-ru", "values-kk")) {
            val words = strings(folder)
            val button = quoted.find(words.getValue("link_refused"))!!.value
            assertTrue(folder, button in words.getValue("link_no_answer"))
        }
    }
}
