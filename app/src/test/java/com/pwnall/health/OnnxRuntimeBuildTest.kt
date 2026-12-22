package com.pwnall.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

/**
 * The ONNX Runtime the app ships is the one tools/onnxruntime-android builds, and stays that way.
 *
 * Microsoft's own AAR has carried a telemetry client since 1.29 — native code that posts to
 * mobile.events.data.microsoft.com, a provider that starts it, INTERNET to let it — and a manifest
 * rule can only switch the start off. This build has none of it compiled in. A dependency bump, or
 * a hand-copied AAR from Maven, would bring it all back without any other test noticing:
 * [NoNetworkPermissionTest] reads the merged manifest, not the native libraries.
 *
 * The AAR is not committed: build.sh makes it on every machine that builds the app, and the build
 * stops at checkOnnxRuntimeAar without it, so what is read here is the AAR built on this machine.
 * build.sh refuses one with telemetry before writing it; this reads it again, with its ABIs, its
 * manifest and its alignment, and holds it and every other side to the release the script pins.
 */
class OnnxRuntimeBuildTest {
    private val script = File("build.gradle.kts").readText()
    private val tools = File("../tools/onnxruntime-android")
    private val buildSh = tools.resolve("build.sh").readText()
    private val aar = File(
        checkNotNull(Regex("""file\("(libs/onnxruntime-android-[^"]+\.aar)"\)""").find(script)) {
            "app/build.gradle.kts names no ONNX Runtime AAR"
        }.groupValues[1],
    )

    @Test
    fun bothShippedAbisAreBuilt() {
        ZipFile(aar).use { zip ->
            val abis = zip.entries().asSequence().map { it.name }
                .filter { it.startsWith("jni/") && it.endsWith("/libonnxruntime.so") }
                .map { it.split('/')[1] }.toSet()
            assertEquals(setOf("arm64-v8a", "armeabi-v7a"), abis)
        }
    }

    @Test
    fun noTelemetryClientIsCompiledIn() {
        ZipFile(aar).use { zip ->
            zip.entries().asSequence().filter { it.name.endsWith(".so") }.forEach { entry ->
                val text = String(zip.getInputStream(entry).readBytes(), Charsets.ISO_8859_1)
                TELEMETRY_MARKERS.forEach { marker -> assertFalse("${entry.name} contains $marker", marker in text) }
            }
            val classes = ZipInputStream(zip.getInputStream(zip.getEntry("classes.jar"))).use { jar ->
                generateSequence { jar.nextEntry }.map { it.name }.toList()
            }
            assertTrue(classes.toString(), classes.any { it == "ai/onnxruntime/OrtEnvironment.class" })
            assertFalse(
                classes.toString(),
                classes.any {
                    "Telemetry" in it ||
                        it.startsWith("ai/onnxruntime/telemetry/")
                },
            )
        }
    }

    @Test
    fun itsManifestAsksForNothing() {
        ZipFile(aar).use { zip ->
            val manifest = zip.getInputStream(zip.getEntry("AndroidManifest.xml")).bufferedReader().readText()
            assertFalse(manifest, "uses-permission" in manifest)
            assertFalse(manifest, "<provider" in manifest)
        }
    }

    /**
     * Built from the commit build.sh pins, as each library's build-info string names it: seven
     * digits, all ONNX Runtime records. An AAR left from another release, or copied in from
     * anywhere else, is another build here even where it passes every check above.
     */
    @Test
    fun itIsBuiltFromTheCommitTheScriptPins() {
        val commit = checkNotNull(Regex("""ORT_COMMIT="\$\{ORT_COMMIT:-([0-9a-f]{40})}"""").find(buildSh)) {
            "build.sh pins no full ORT_COMMIT"
        }.groupValues[1]
        ZipFile(aar).use { zip ->
            val libraries = zip.entries().asSequence().filter { it.name.endsWith("/libonnxruntime.so") }.toList()
            assertTrue(aar.name, libraries.isNotEmpty())
            libraries.forEach { entry ->
                val text = String(zip.getInputStream(entry).readBytes(), Charsets.ISO_8859_1)
                assertTrue(entry.name, "git-commit-id=${commit.take(COMMIT_DIGITS)}," in text)
            }
        }
    }

    /**
     * One release of ONNX Runtime on every side. The JVM tests load the desktop runtime from Maven, and
     * what they show holds for the phone only while that is the release the AAR is built from;
     * build.sh is what the AAR is made by, and the README beside it says how. Raised alone, any one of
     * the four passes every other gate.
     */
    @Test
    fun everySideNamesTheReleaseTheScriptBuilds() {
        val version = checkNotNull(Regex("""ORT_TAG="\$\{ORT_TAG:-v(\d+\.\d+\.\d+)}"""").find(buildSh)) {
            "build.sh names no ORT_TAG release"
        }.groupValues[1]
        assertEquals("the AAR the app is built with", "onnxruntime-android-$version-pwnall.aar", aar.name)
        assertTrue("the JVM tests' desktop runtime", "\"com.microsoft.onnxruntime:onnxruntime:$version\"" in script)
        val readme = tools.resolve("README.md").readText()
        assertTrue("README.md", "onnxruntime==$version" in readme && "the tag `v$version`" in readme)
    }

    /** Google Play refuses native code whose loadable segments are not aligned to 16 KB. */
    @Test
    fun itsLibrariesAreSixteenKilobyteAligned() {
        ZipFile(aar).use { zip ->
            zip.entries().asSequence().filter { it.name.endsWith(".so") }.forEach { entry ->
                val alignments = loadAlignments(zip.getInputStream(entry).readBytes())
                assertTrue(entry.name, alignments.isNotEmpty() && alignments.all { it >= SIXTEEN_KB })
            }
        }
    }

    /** p_align of every PT_LOAD program header, from the ELF header's own table. */
    private fun loadAlignments(elf: ByteArray): List<Long> {
        val buffer = ByteBuffer.wrap(elf).order(ByteOrder.LITTLE_ENDIAN)
        val is64 = elf[ELF_CLASS].toInt() == ELF_CLASS_64
        val tableAt = if (is64) buffer.getLong(PH_OFFSET_64) else buffer.getInt(PH_OFFSET_32).toLong()
        val entrySize = buffer.getShort(if (is64) PH_ENTRY_SIZE_64 else PH_ENTRY_SIZE_32).toInt()
        val count = buffer.getShort(if (is64) PH_COUNT_64 else PH_COUNT_32).toInt()
        return (0 until count).mapNotNull { index ->
            val at = (tableAt + index * entrySize).toInt()
            if (buffer.getInt(at) != PT_LOAD) {
                null
            } else if (is64) {
                buffer.getLong(at + P_ALIGN_64)
            } else {
                buffer.getInt(at + P_ALIGN_32).toLong()
            }
        }
    }

    private companion object {
        val TELEMETRY_MARKERS = listOf("mobile.events.data.microsoft.com", "OneCollector")
        const val COMMIT_DIGITS = 7
        const val SIXTEEN_KB = 16_384L
        const val ELF_CLASS = 4
        const val ELF_CLASS_64 = 2
        const val PH_OFFSET_64 = 0x20
        const val PH_OFFSET_32 = 0x1C
        const val PH_ENTRY_SIZE_64 = 0x36
        const val PH_ENTRY_SIZE_32 = 0x2A
        const val PH_COUNT_64 = 0x38
        const val PH_COUNT_32 = 0x2C
        const val PT_LOAD = 1
        const val P_ALIGN_64 = 0x30
        const val P_ALIGN_32 = 0x1C
    }
}
