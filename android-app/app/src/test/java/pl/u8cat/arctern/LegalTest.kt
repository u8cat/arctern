package pl.u8cat.arctern

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.u8cat.arctern.ui.screens.Legal
import java.io.File

class LegalTest {

    private fun asset(path: String) = File("src/main/assets/$path")

    /** The build's library list (AboutLibraries), made before the tests run. */
    private val built = File("build/generated/aboutLibraries/debug/res/raw/aboutlibraries.json")

    @Test
    fun everyLicenceIsBundledOrLinked() {
        assertTrue(File("../../LICENSE").isFile) // the app's own, copied in while building
        val libraries = if (built.isFile) Legal.libraries(built.readText()) else emptyList()
        for (notice in Legal.software + libraries + Legal.data) {
            notice.text?.let { assertTrue(it, asset(it).isFile) }
            assertTrue(notice.name, notice.text != null || notice.link != null || Legal.isPublicDomain(notice))
        }
    }

    @Test
    fun libraries_areGroupedByOwner_withTheirLicenceTexts() {
        fun lib(id: String, name: String, owner: String?, licence: String) =
            "{\"uniqueId\":\"$id\",\"name\":\"$name\",\"artifactVersion\":\"1.0\",\"licenses\":[\"$licence\"]" +
                (owner?.let { ",\"organization\":{\"name\":\"$it\"}" } ?: "") + "}"
        val json = "{\"libraries\":[" + listOf(
            lib("androidx.a:a", "A", "The Android Open Source Project", "Apache-2.0"),
            lib("androidx.b:b", "B", "The Android Open Source Project", "Apache-2.0"),
            lib("androidx.c:c", "C", "The Android Open Source Project", "Apache-2.0"),
            lib("org.maplibre.gl:android-sdk-opengl", "MapLibre Android", "MapLibre", "BSD-2-Clause"),
            lib("org.json:json", "JSON in Java", null, "pd"),
        ).joinToString(",") + "],\"licenses\":{\"pd\":{\"name\":\"Public Domain\",\"url\":\"https://example.org/LICENSE\"}}}"
        val notices = Legal.libraries(json).associateBy { it.name }
        assertEquals(setOf("The Android Open Source Project", "MapLibre Android", "JSON in Java"), notices.keys)
        assertEquals("licenses/Apache-2.0.txt", notices.getValue("The Android Open Source Project").text)
        assertTrue(notices.getValue("The Android Open Source Project").about.startsWith("3 libraries: A 1.0, B 1.0, C 1.0"))
        assertEquals("licenses/MapLibre-Native-Android.txt", notices.getValue("MapLibre Android").text)
        assertEquals("BSD 2-Clause License", notices.getValue("MapLibre Android").license)
        assertEquals("Public domain", notices.getValue("JSON in Java").license)
        assertEquals(null, notices.getValue("JSON in Java").text)
        assertEquals("https://example.org/LICENSE", notices.getValue("JSON in Java").link)
    }

    @Test
    fun arcternsLicence_isTheRepositorysLicense_copiedInWhileBuilding() {
        // No copy kept with the other texts: the build's copyLicense puts LICENSE there, so the two can't differ.
        assertFalse(asset(Legal.ARCTERN).exists())
        assertTrue(File("../../LICENSE").readText().startsWith("Copyright"))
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
