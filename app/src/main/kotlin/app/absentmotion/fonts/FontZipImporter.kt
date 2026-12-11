package app.absentmotion.fonts

import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

object FontZipImporter {
    private const val MAX_ENTRIES = 128
    private const val MAX_FONT_BYTES = 32 * 1024 * 1024
    private const val MAX_TOTAL_BYTES = 96 * 1024 * 1024L

    fun hasValidFontHeader(file: File): Boolean {
        if (!file.isFile || file.length() < 12) return false
        val head = file.inputStream().use { it.readNBytes(4) }
        if (head.size < 4) return false
        return head.contentEquals(byteArrayOf(0, 1, 0, 0)) ||
            head.contentEquals("true".toByteArray(Charsets.US_ASCII)) ||
            head.contentEquals("OTTO".toByteArray(Charsets.US_ASCII)) ||
            head.contentEquals("ttcf".toByteArray(Charsets.US_ASCII))
    }

    fun isSupportedFontEntry(entryName: String): Boolean {
        if (entryName.contains("..")) return false
        val normalized = entryName.replace('\\', '/')
        if (normalized.startsWith("__MACOSX/")) return false
        val leaf = normalized.substringAfterLast('/')
        if (leaf.isBlank() || leaf.startsWith(".")) return false
        val ext = leaf.substringAfterLast('.', "").lowercase()
        return ext == "ttf" || ext == "otf"
    }

    fun extractFontFiles(
        zipStream: InputStream,
        scratchDir: File,
        onFontFile: (entryName: String, file: File) -> Unit,
    ) {
        scratchDir.mkdirs()
        val zis = ZipInputStream(BufferedInputStream(zipStream))
        var entriesSeen = 0
        var totalBytes = 0L
        while (true) {
            val entry = zis.nextEntry ?: break
            entriesSeen++
            require(entriesSeen <= MAX_ENTRIES) { "ZIP archive contains too many entries." }
            if (!entry.isDirectory && isSupportedFontEntry(entry.name)) {
                val leaf = entry.name.replace('\\', '/').substringAfterLast('/')
                val ext = leaf.substringAfterLast('.', "ttf").lowercase()
                val temp = File.createTempFile("zipfont-", ".$ext", scratchDir)
                try {
                    var fileBytes = 0
                    temp.outputStream().use { out ->
                        val buffer = ByteArray(8192)
                        while (true) {
                            val read = zis.read(buffer)
                            if (read < 0) break
                            fileBytes += read
                            totalBytes += read
                            require(fileBytes <= MAX_FONT_BYTES) { "Font inside ZIP is too large." }
                            require(totalBytes <= MAX_TOTAL_BYTES) { "ZIP font archive is too large." }
                            out.write(buffer, 0, read)
                        }
                    }
                    if (hasValidFontHeader(temp)) {
                        onFontFile(leaf, temp)
                    }
                } finally {
                    if (temp.exists()) temp.delete()
                }
            }
            zis.closeEntry()
        }
    }
}
