package pl.u8cat.arctern

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.u8cat.arctern.ui.screens.Legal
import java.io.File

class LegalTest {

    private fun asset(path: String) = File("src/main/assets/$path")

    @Test
    fun everyLicenceIsBundledOrLinked() {
        assertTrue(asset(Legal.ARCTERN).isFile)
        for (notice in Legal.software + Legal.data) {
            notice.text?.let { assertTrue(it, asset(it).isFile) }
            assertTrue(notice.name, notice.text != null || notice.link != null)
        }
    }

    @Test
    fun arcternsLicence_isTheRepositorysLicense() {
        assertEquals(File("../../LICENSE").readText(), asset(Legal.ARCTERN).readText())
    }

    @Test
    fun readmeLicenceLinks_pointToBundledTexts() {
        val readme = File("../../README.md").readText()
        val link = Regex("""\]\((?:\./)?(android-app/app/src/main/assets/[^)]+)\)""")
        val links = link.findAll(readme).map { it.groupValues[1] }.toList()
        assertTrue(links.isNotEmpty())
        for (link in links) assertTrue(link, File("../../$link").isFile)
    }

    @Test
    fun paragraphs_joinWrappedLines_butKeepTitlesAndItems() {
        val text = "  Some License\n  Version 1\n\n" +
            "Redistribution and use in source and binary forms, with or without\n" +
            "modification, are permitted.\n\n" +
            "1. Redistributions of source code must retain the above copyright notice,\n" +
            "   this list of conditions and the following disclaimer.\n" +
            "2. Redistributions in binary form must reproduce the above copyright notice.\n"
        assertEquals(
            listOf(
                "Some License\nVersion 1",
                "Redistribution and use in source and binary forms, with or without modification, are permitted.",
                "1. Redistributions of source code must retain the above copyright notice, " +
                    "this list of conditions and the following disclaimer.\n" +
                    "2. Redistributions in binary form must reproduce the above copyright notice.",
            ),
            Legal.paragraphs(text),
        )
    }
}
