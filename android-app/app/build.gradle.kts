import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Properties
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
    id("com.mikepenz.aboutlibraries.plugin.android")
}

val keystoreProperties = Properties().apply {
    val f = rootProject.file("../keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "pl.u8cat.arctern"
    compileSdk = 36

    defaultConfig {
        applicationId = "pl.u8cat.arctern"
        minSdk = 26
        targetSdk = 36
        versionCode = 103
        versionName = "0.1.3"
        // No 32-bit x86: hardly any such device runs Android 8 or later; x86-64 stays for Chromebooks and the emulator.
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
    }

    signingConfigs {
        create("release") {
            if (keystoreProperties.isNotEmpty()) {
                storeFile = file(keystoreProperties["storeFile"] as String)
                storePassword = keystoreProperties["storePassword"] as String
                keyAlias = keystoreProperties["keyAlias"] as String
                keyPassword = keystoreProperties["keyPassword"] as String
            }
        }
    }

    buildTypes {
        debug {
            // Installs next to the release build, as "Arctern Debug" (src/debug/res) with its own data.
            applicationIdSuffix = ".debug"
        }
        release {
            // Leaves out code and resources nothing uses; names are kept (proguard-rules.pro), so crash reports
            // stay readable.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        // Native code (the map engine) compressed in the APK, a third of its size; the phone unpacks it on install.
        jniLibs.useLegacyPackaging = true
    }

    applicationVariants.all {
        val variant = this
        variant.outputs.all {
            val output = this as com.android.build.gradle.internal.api.BaseVariantOutputImpl
            output.outputFileName = "arctern-${variant.versionName}-${variant.name}.apk"
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

// The libraries the app ships, direct and indirect, with their licences, listed while building (R.raw.aboutlibraries)
// for Settings → Legal information. Nothing is fetched: licence texts come from the app's own assets/licenses.
aboutLibraries {
    offlineMode = true
    collect {
        includePlatform = false // version lists (BOMs), which ship no code
    }
    export {
        excludeFields.addAll("funding")
    }
    license {
        // A library under a licence the app has no text for (Legal.libraries) stops the build, to add its text first.
        strictMode = com.mikepenz.aboutlibraries.plugin.StrictMode.FAIL
        // Matched by licence id or name. Public domain asks nothing, under whatever name a library gives it.
        allowedLicenses.addAll("Apache-2.0", "Public Domain", "CC0-1.0", "Unlicense")
        allowedLicensesMap = mapOf(
            "BSD-2-Clause" to listOf("org.maplibre.gl"), // its notice file, licenses/MapLibre-Native-Android.txt
        )
    }
    library {
        duplicationMode = com.mikepenz.aboutlibraries.plugin.DuplicateMode.MERGE
    }
}

// The map's bundled data is downloaded while building, not kept in git (docs/technical.md, "Maps and globe"): the
// world map's low zoom levels from the newest Protomaps build, and the label fonts and stars from fixed commits, checked.
val fetchWorldMap = tasks.register<FetchWorldMap>("fetchWorldMap") {
    outputDir.set(layout.buildDirectory.dir("generated/map/world"))
}
val fetchMapFonts = tasks.register<FetchMapFonts>("fetchMapFonts") {
    outputDir.set(layout.buildDirectory.dir("generated/map/fonts"))
}
val fetchStars = tasks.register<FetchStars>("fetchStars") {
    outputDir.set(layout.buildDirectory.dir("generated/map/stars"))
}
androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(fetchWorldMap, FetchWorldMap::outputDir)
        variant.sources.assets?.addGeneratedSourceDirectory(fetchMapFonts, FetchMapFonts::outputDir)
        variant.sources.assets?.addGeneratedSourceDirectory(fetchStars, FetchStars::outputDir)
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.navigation:navigation-compose:2.8.5")

    // Room
    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")

    // Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")


    // SVG drawing, for airline icons the user picks as SVG files (Apache-2.0)
    implementation("com.caverock:androidsvg-aar:1.4")

    // Vector maps and the globe (BSD-2-Clause), OpenGL ES build; a globe pre-release until globe is in a stable one
    implementation("org.maplibre.gl:android-sdk-opengl:2026.11.2-globe")

    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")

    testImplementation("junit:junit:4.13.2")
    // Android has org.json built in, and its copy always wins at run time: bundling another let R8 inline that
    // copy's internals into release builds, which then crashed. The JVM unit tests, which lack Android's, get this one.
    testImplementation("org.json:json:20240303")
}

object Http {
    /** Reads [length] bytes of [url] from [start] (an HTTP range request). */
    fun range(url: String, start: Long, length: Long): ByteArray {
        var last: Exception? = null
        repeat(5) {
            try {
                val c = URI(url).toURL().openConnection() as HttpURLConnection
                c.setRequestProperty("Range", "bytes=$start-${start + length - 1}")
                c.setRequestProperty("User-Agent", "Arctern build (github.com/u8cat/arctern)")
                c.connectTimeout = 30_000
                c.readTimeout = 120_000
                val bytes = c.inputStream.use { it.readBytes() }
                check(bytes.size.toLong() == length) { "$url: got ${bytes.size} of $length bytes" }
                return bytes
            } catch (e: Exception) {
                last = e
            }
        }
        throw GradleException("Could not read $url", last)
    }

    fun all(url: String): ByteArray {
        val c = URI(url).toURL().openConnection() as HttpURLConnection
        c.setRequestProperty("User-Agent", "Arctern build (github.com/u8cat/arctern)")
        c.connectTimeout = 30_000
        c.readTimeout = 120_000
        return c.inputStream.use { it.readBytes() }
    }
}

/**
 * The world map's zoom levels 0 to [maxZoom] (land, water, borders, places), cut out of the newest Protomaps
 * basemap build with the schema the app's styles are written for ([schema]), into `map/world.pmtiles`. Done once:
 * after that the file is kept until the build folder is cleaned.
 */
abstract class FetchWorldMap : DefaultTask() {
    @get:OutputDirectory abstract val outputDir: DirectoryProperty
    @get:Input val maxZoom = 4
    @get:Input val schema = 4

    @TaskAction
    fun fetch() {
        val out = outputDir.get().file("map/world.pmtiles").asFile
        if (out.isFile && out.length() > 0) return
        val builds = String(Http.all("https://build-metadata.protomaps.dev/builds.json"))
        val key = Regex("\"key\":\\s*\"(\\d{8}\\.pmtiles)\"[^}]*?\"version\":\\s*\"$schema\\.")
            .findAll(builds).map { it.groupValues[1] }.maxOrNull()
            ?: throw GradleException("No Protomaps build with schema $schema in builds.json")
        val url = "https://build.protomaps.com/$key"
        logger.lifecycle("Cutting zoom 0–$maxZoom out of $url")
        out.parentFile.mkdirs()
        // Written aside and then moved, so a build stopped half-way leaves no cut-off map behind.
        val part = File(out.path + ".part")
        part.writeBytes(PmTiles.extract(url, maxZoom))
        check(part.renameTo(out)) { "Could not move $part to $out" }
    }
}

/**
 * The label fonts' glyph ranges from protomaps/basemaps-assets at [commit], each checked against its SHA-256. Their
 * licence (SIL OFL 1.1) is kept with the others in assets/licenses.
 */
abstract class FetchMapFonts : DefaultTask() {
    @get:OutputDirectory abstract val outputDir: DirectoryProperty
    @get:Input val commit = "028c18f713baecad011301ff7a69acc39bcc2ae7"
    @get:Input val fontNames = mapOf(
        "Noto Sans Regular" to "NotoSans-Regular",
        "Noto Sans Medium" to "NotoSans-Medium",
        "Noto Sans Devanagari Regular v1" to "NotoSansDevanagari-Regular-v1",
    )
    @get:Input val files = mapOf(
        "Noto Sans Regular/0-255.pbf" to "62c6d49b15fa836eb6aa45e259c7ca6762f44b011b09e47776efbe4a6db1b397",
        "Noto Sans Regular/256-511.pbf" to "2eca7561f9f566bcacfda5dd04fb5880baec1328ec0f5484678289a13994de8a",
        "Noto Sans Regular/512-767.pbf" to "6abc80badad0e823e228ab739515be257c8b33bc68bb077dd873030e9b2d143a",
        "Noto Sans Regular/768-1023.pbf" to "537ccbee79180f4f8b3f6d2bdd27df979260ce1a0358c40d7aa7db505d9b03aa",
        "Noto Sans Regular/7680-7935.pbf" to "b9100ec886dff647198802c41d1ca6df9e6f82325179d8d71e3d377b5fe8682e",
        "Noto Sans Regular/8192-8447.pbf" to "8ea977a587352fe31b4159ffdbc9a40be79056f2472017c742ea1e4a931864b9",
        // Other scripts, for a place shown by its local name: Cyrillic; Hebrew (with Armenian); Arabic, Arabic
        // Supplement and Extended-A (with Syriac, Thaana, N'Ko); Devanagari (with Bengali); Thai (with Lao); the
        // presentation forms Arabic is drawn in once its letters are joined.
        "Noto Sans Regular/1024-1279.pbf" to "302231023f7048d9694a7b3f3b737c8bc378f5af0175aed5bb4f2f3b6188919a",
        "Noto Sans Regular/1280-1535.pbf" to "34345ffc1a3c6748147e079a7971a4ef10561f721fdf76a4a91491280ab8bccb",
        "Noto Sans Regular/1536-1791.pbf" to "f46850e6574d817d58d96b91196739c77c1b570a7b4f992ff1380d2b4d5d631f",
        "Noto Sans Regular/1792-2047.pbf" to "43ed9f47288d5b73aef7a2bba7599c1ce0bb3de66a2038cb91506eb7af206faf",
        "Noto Sans Regular/2048-2303.pbf" to "1eb84ceb75d74dffca8f9e7c724482dddabd985ea73ad299216fcb065fb5ced4",
        "Noto Sans Regular/2304-2559.pbf" to "bb028d993a03231296d984d38b8627975d8b97768231c5a811305a98b37181d6",
        "Noto Sans Regular/3584-3839.pbf" to "6ddbd10873186e1bdd270232b64819587edc06e1d8432baa2a163ace2331bd61",
        "Noto Sans Regular/64256-64511.pbf" to "f4de4e219fb88e4856a6c278181d610761d39db843aef1461d1be11e0a391217",
        "Noto Sans Regular/64512-64767.pbf" to "22e42bbe87a8aacdab995a711bf9a462fcd0b4de93532547f9ffaa8a40830078",
        "Noto Sans Regular/64768-65023.pbf" to "44087210f489a142c4404087f0b0e3f9494aa7c513df7e704c377b71484b60f2",
        "Noto Sans Regular/65024-65279.pbf" to "79839b70b48fa9c4cae32f946571481c167adc35eae404044d1ca74514f731b1",
        // Devanagari shaped in advance (Protomaps' "pgf:" names), which the map engine can't shape itself.
        "Noto Sans Devanagari Regular v1/62720-62975.pbf" to "a0a09f66e93e2bb5a0d215513c1a88968fd2aad43f71a8346156df481f8961ff",
        "Noto Sans Devanagari Regular v1/62976-63231.pbf" to "be7f98b6c4901402e099c162f04ca7a09deb59c0b540c765726b6c25402747d9",
        "Noto Sans Devanagari Regular v1/63232-63487.pbf" to "6b378bfde50aa44c346e772fa2b4dd5a5dce69b7ef743d037abc18dd6587da76",
        "Noto Sans Devanagari Regular v1/63488-63743.pbf" to "2f3c6b937839e3e46b3e024f1a8680683db67dd4ff62cd83347635e0f8947a9f",
        "Noto Sans Medium/0-255.pbf" to "ba2f0118dd024e3041b158e5f9eb49bc0a658019f53f458e9f5c0b8efcd79b91",
        "Noto Sans Medium/256-511.pbf" to "d5e801a1a5b1d409d3298c3a1e1ca76328e2314a751078833a618620e8e66e4d",
        "Noto Sans Medium/512-767.pbf" to "985e56060887a8e774fdf62ec4619f26bd44d264fcb837d315023f87d768f8e2",
        "Noto Sans Medium/768-1023.pbf" to "4b92939b4d3779b2d0b6be5b69c105e8c88352c047170e474011e82511ac03e9",
        "Noto Sans Medium/7680-7935.pbf" to "21c35a285f8abc65e05bd55e80f8782d10a179831a83b31d983aa00a783a258b",
        "Noto Sans Medium/8192-8447.pbf" to "cc38e4956207f0edba1aaf749b61e8f6f1678ef1ad443d32ee285b21d0eb67aa",
    )

    @TaskAction
    fun fetch() {
        val dir = outputDir.get().dir("map/fonts").asFile
        // Saved under the style's font names, without spaces, as glyph URLs carry them.
        fun target(path: String) = File(dir, fontNames.getValue(path.substringBefore('/')) + "/" + path.substringAfter('/'))
        val wanted = files.keys.map { target(it).canonicalFile }.toSet()
        outputDir.get().asFile.walkBottomUp().filter { it.isFile && it.canonicalFile !in wanted }.forEach { it.delete() }
        for ((path, sha256) in files) {
            val out = target(path)
            if (out.isFile && sha256(out.readBytes()) == sha256) continue
            val bytes = Http.all("https://raw.githubusercontent.com/protomaps/basemaps-assets/$commit/fonts/${path.replace(" ", "%20")}")
            if (sha256(bytes) != sha256) throw GradleException("fonts/$path from $commit does not match its SHA-256")
            out.parentFile.mkdirs()
            out.writeBytes(bytes)
        }
    }

    private fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
}

/**
 * The stars behind the globe: those to magnitude [maxMagnitude] from the HYG database v4.4 (CC BY-SA 4.0, by David
 * Nash) at [commit] on Codeberg, checked against its SHA-256, into `map/stars.bin` (CC BY-SA 4.0 too): the count
 * (Int32), then for each star, brightest first, its direction (Float32 x, y, z: equatorial, J2000) and magnitude
 * (Int16, hundredths), all little-endian. Done once: kept until the build folder is cleaned.
 */
abstract class FetchStars : DefaultTask() {
    @get:OutputDirectory abstract val outputDir: DirectoryProperty
    @get:Input val commit = "53e3df311869e813ace5f1ad2ec4ce909f13256c"
    @get:Input val sha256 = "00b349893b9a53106dd488d8371e8d2fa586043e500bb3cdb8bff3931682197d"
    @get:Input val maxMagnitude = 6.5

    @TaskAction
    fun fetch() {
        val out = outputDir.get().file("map/stars.bin").asFile
        if (out.isFile && out.length() > 0) return
        val gz = Http.all("https://codeberg.org/astronexus/hyg/media/commit/$commit/data/hyg/CURRENT/hyg_v44.csv.gz")
        val digest = MessageDigest.getInstance("SHA-256").digest(gz).joinToString("") { "%02x".format(it) }
        if (digest != sha256) throw GradleException("hyg_v44.csv.gz from $commit does not match its SHA-256")
        class Star(val x: Float, val y: Float, val z: Float, val mag: Double)
        val stars = mutableListOf<Star>()
        GZIPInputStream(gz.inputStream()).bufferedReader().useLines { lines ->
            var columns: Map<String, Int> = emptyMap()
            for (line in lines) {
                val cells = csvCells(line)
                if (columns.isEmpty()) { columns = cells.withIndex().associate { it.value to it.index }; continue }
                fun cell(name: String) = cells[columns.getValue(name)]
                if (cell("id") == "0") continue // the Sun
                val mag = cell("mag").toDoubleOrNull() ?: continue
                if (mag > maxMagnitude) continue
                val ra = cell("rarad").toDouble()
                val dec = cell("decrad").toDouble()
                stars += Star((Math.cos(dec) * Math.cos(ra)).toFloat(), (Math.cos(dec) * Math.sin(ra)).toFloat(), Math.sin(dec).toFloat(), mag)
            }
        }
        stars.sortBy { it.mag }
        val buffer = ByteBuffer.allocate(4 + stars.size * 14).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putInt(stars.size)
        for (s in stars) buffer.putFloat(s.x).putFloat(s.y).putFloat(s.z).putShort(Math.round(s.mag * 100).toInt().toShort())
        out.parentFile.mkdirs()
        val part = File(out.path + ".part")
        part.writeBytes(buffer.array())
        check(part.renameTo(out)) { "Could not move $part to $out" }
        logger.lifecycle("${stars.size} stars to magnitude $maxMagnitude from HYG")
    }

    /** One CSV line's cells; quotes around a cell are dropped, and commas inside them kept. */
    private fun csvCells(line: String): List<String> {
        val cells = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        for (ch in line) {
            when {
                ch == '"' -> quoted = !quoted
                ch == ',' && !quoted -> { cells += cell.toString(); cell.setLength(0) }
                else -> cell.append(ch)
            }
        }
        cells += cell.toString()
        return cells
    }
}

/** Cuts the lowest zoom levels out of a PMTiles v3 archive on the web, reading only the byte ranges it needs. */
object PmTiles {
    private class Entry(val id: Long, val run: Long, val length: Long, val offset: Long)

    fun extract(url: String, maxZoom: Int): ByteArray {
        val h = ByteBuffer.wrap(Http.range(url, 0, 127)).order(ByteOrder.LITTLE_ENDIAN)
        check(String(h.array(), 0, 7) == "PMTiles" && h.get(7).toInt() == 3) { "$url is not PMTiles v3" }
        val rootOff = h.getLong(8); val rootLen = h.getLong(16)
        val metaOff = h.getLong(24); val metaLen = h.getLong(32)
        val leafOff = h.getLong(40); val dataOff = h.getLong(56)
        check(h.get(97).toInt() == 2) { "directories not gzipped" }
        val tileCompression = h.get(98); val tileType = h.get(99)
        val bounds = ByteArray(16).also { h.position(102); h.get(it) }
        val maxId = (0..maxZoom).sumOf { 1L shl (2 * it) } - 1

        val found = mutableListOf<Entry>()
        fun walk(raw: ByteArray) {
            for (e in readDirectory(raw)) {
                if (e.id > maxId) break
                if (e.run == 0L) walk(Http.range(url, leafOff + e.offset, e.length))
                else found += Entry(e.id, minOf(e.run, maxId - e.id + 1), e.length, e.offset)
            }
        }
        walk(Http.range(url, rootOff, rootLen))

        // The archive is clustered: these tiles sit together, so read their span at once.
        val lo = found.minOf { it.offset }
        val hi = found.maxOf { it.offset + it.length }
        val span = Http.range(url, dataOff + lo, hi - lo)
        val data = ByteArrayOutputStream()
        val placed = HashMap<Long, Long>()
        val entries = found.map { e ->
            val at = placed.getOrPut(e.offset) {
                data.size().toLong().also { data.write(span, (e.offset - lo).toInt(), e.length.toInt()) }
            }
            Entry(e.id, e.run, e.length, at)
        }

        val meta = String(gunzip(Http.range(url, metaOff, metaLen)))
            .replace(Regex("\"maxzoom\":\\s*\\d+"), "\"maxzoom\":$maxZoom")
        val metaRaw = gzip(meta.toByteArray())
        val root = gzip(writeDirectory(entries))
        val dataBytes = data.toByteArray()
        val metaStart = 127L + root.size
        val dataStart = metaStart + metaRaw.size
        val header = ByteBuffer.allocate(127).order(ByteOrder.LITTLE_ENDIAN)
        header.put("PMTiles".toByteArray()).put(3)
        header.putLong(127).putLong(root.size.toLong())
        header.putLong(metaStart).putLong(metaRaw.size.toLong())
        header.putLong(dataStart + dataBytes.size).putLong(0) // no leaf directories
        header.putLong(dataStart).putLong(dataBytes.size.toLong())
        header.putLong(entries.sumOf { it.run }).putLong(entries.size.toLong()).putLong(placed.size.toLong())
        header.put(1).put(2).put(tileCompression).put(tileType).put(0).put(maxZoom.toByte())
        header.put(bounds).put(0).putInt(0).putInt(0)
        return header.array() + root + metaRaw + dataBytes
    }

    private fun readDirectory(raw: ByteArray): List<Entry> {
        val b = gunzip(raw)
        var pos = 0
        fun varint(): Long {
            var shift = 0; var result = 0L
            while (true) {
                val byte = b[pos++].toInt() and 0xFF
                result = result or ((byte and 0x7F).toLong() shl shift)
                if (byte < 0x80) return result
                shift += 7
            }
        }
        val n = varint().toInt()
        var last = 0L
        val ids = LongArray(n) { last += varint(); last }
        val runs = LongArray(n) { varint() }
        val lengths = LongArray(n) { varint() }
        val offsets = LongArray(n)
        for (i in 0 until n) {
            val v = varint()
            offsets[i] = if (v == 0L && i > 0) offsets[i - 1] + lengths[i - 1] else v - 1
        }
        return (0 until n).map { Entry(ids[it], runs[it], lengths[it], offsets[it]) }
    }

    private fun writeDirectory(entries: List<Entry>): ByteArray {
        val out = ByteArrayOutputStream()
        fun varint(value: Long) {
            var v = value
            while (v >= 0x80) { out.write(((v and 0x7F) or 0x80).toInt()); v = v ushr 7 }
            out.write(v.toInt())
        }
        varint(entries.size.toLong())
        var last = 0L
        for (e in entries) { varint(e.id - last); last = e.id }
        for (e in entries) varint(e.run)
        for (e in entries) varint(e.length)
        entries.forEachIndexed { i, e ->
            val follows = i > 0 && e.offset == entries[i - 1].offset + entries[i - 1].length
            varint(if (follows) 0 else e.offset + 1)
        }
        return out.toByteArray()
    }

    private fun gunzip(b: ByteArray) = GZIPInputStream(b.inputStream()).use { it.readBytes() }

    private fun gzip(b: ByteArray): ByteArray =
        ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(b) } }.toByteArray()
}
