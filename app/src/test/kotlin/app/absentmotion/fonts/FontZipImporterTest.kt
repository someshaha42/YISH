package app.absentmotion.fonts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class FontZipImporterTest {
    @Rule
    @JvmField
    val tempDir = TemporaryFolder()

    @Test
    fun filtersSupportedFontEntryNamesSafely() {
        assertTrue(FontZipImporter.isSupportedFontEntry("Roboto-Regular.ttf"))
        assertTrue(FontZipImporter.isSupportedFontEntry("fonts/DisplayFont.OTF"))
        assertFalse(FontZipImporter.isSupportedFontEntry("__MACOSX/._Roboto.ttf"))
        assertFalse(FontZipImporter.isSupportedFontEntry("../evil.ttf"))
        assertFalse(FontZipImporter.isSupportedFontEntry(".hidden.ttf"))
        assertFalse(FontZipImporter.isSupportedFontEntry("OFL.txt"))
        assertFalse(FontZipImporter.isSupportedFontEntry("preview.png"))
    }

    @Test
    fun extractsValidTtfAndOtfFromZipAndSkipsInvalidFiles() {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("CustomPack/Alpha.ttf"))
            zos.write(byteArrayOf(0, 1, 0, 0, 0, 12, 0, 0, 0, 0, 0, 0, 1, 2))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("CustomPack/Beta.otf"))
            zos.write("OTTO\u0000\u000c\u0000\u0000\u0000\u0000\u0000\u0000".toByteArray(Charsets.US_ASCII))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("CustomPack/Fake.ttf"))
            zos.write("NOT_A_FONT_HEADER".toByteArray(Charsets.US_ASCII))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("__MACOSX/._Alpha.ttf"))
            zos.write(byteArrayOf(0, 1, 0, 0, 0, 12, 0, 0, 0, 0, 0, 0))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("README.txt"))
            zos.write("ignored".toByteArray())
            zos.closeEntry()
        }

        val imported = mutableListOf<String>()
        FontZipImporter.extractFontFiles(
            ByteArrayInputStream(baos.toByteArray()),
            tempDir.newFolder("scratch"),
        ) { entryName, file ->
            assertTrue(file.isFile)
            assertTrue(FontZipImporter.hasValidFontHeader(file))
            imported += entryName
        }

        assertEquals(listOf("Alpha.ttf", "Beta.otf"), imported)
    }
}
