package com.dchernykh.racegpstracker

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** Every string the rider reads exists in English, Russian and Kazakh (constitution, principle VI). */
class StringsTest {
    private fun names(folder: String): Set<String> {
        val document =
            DocumentBuilderFactory
                .newInstance()
                .newDocumentBuilder()
                .parse(File("src/main/res/$folder/strings.xml"))
        val strings = document.getElementsByTagName("string")
        return (0 until strings.length)
            .map {
                strings
                    .item(it)
                    .attributes
                    .getNamedItem("name")
                    .nodeValue
            }.toSet()
    }

    @Test
    fun everyStringIsInTheThreeLanguages() {
        val english = names("values")
        assertEquals(english, names("values-ru"))
        assertEquals(english, names("values-kk"))
    }
}
