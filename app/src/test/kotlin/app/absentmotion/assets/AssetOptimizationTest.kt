package app.absentmotion.assets

import app.absentmotion.TestData
import org.junit.Assert.assertTrue
import org.junit.Test

class AssetOptimizationTest {
    private val mainRes = TestData.project.resolve("app/src/main/res")
    private val mainAssets = TestData.project.resolve("app/src/main/assets")

    @Test
    fun preRenderedWebpAndFrameSequenceAssetsExist() {
        val animDir = mainAssets.resolve("animations")
        listOf("anim_intro.webp", "anim_loading.webp", "anim_exporting.webp").forEach { name ->
            val f = animDir.resolve(name)
            assertTrue("Missing animated WebP: $name", f.isFile && f.length() > 100)
        }
        val framesDir = animDir.resolve("frames")
        (0..7).forEach { i ->
            val f = framesDir.resolve("proc_%02d.webp".format(i))
            assertTrue("Missing frame WebP: ${f.name}", f.isFile && f.length() > 50)
        }
    }

    @Test
    fun webpBackdropsAndVectorIconXmlDrawablesExist() {
        val drawableDir = mainRes.resolve("drawable")
        val webps = listOf(
            "bg_solid_dark.webp", "bg_solid_panel.webp", "bg_solid_card.webp",
            "bg_solid_sheet.webp", "bg_solid_accent.webp", "bg_solid_navy.webp",
            "bg_solid_pill.webp", "bg_solid_scrim.webp", "bg_checker_tile.webp",
        )
        webps.forEach { name ->
            val f = drawableDir.resolve(name)
            assertTrue("Missing WebP backdrop: $name", f.isFile && f.length() > 30)
        }

        val vectorIcons = drawableDir.listFiles { f -> f.isFile && f.name.startsWith("ic_") && f.name.endsWith(".xml") }.orEmpty()
        assertTrue("Expected >= 200 vector XML icons, found ${vectorIcons.size}", vectorIcons.size >= 200)
    }

    @Test
    fun mp3SoundEffectsExist() {
        val rawDir = mainRes.resolve("raw")
        listOf("sfx_click.mp3", "sfx_process.mp3", "sfx_done.mp3").forEach { name ->
            val f = rawDir.resolve(name)
            assertTrue("Missing MP3 sound effect: $name", f.isFile && f.length() > 100)
        }
    }
}
