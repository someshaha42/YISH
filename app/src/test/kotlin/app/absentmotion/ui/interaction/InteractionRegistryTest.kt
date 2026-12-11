package app.absentmotion.ui.interaction

import app.absentmotion.TestData
import app.absentmotion.model.Animations
import app.absentmotion.model.TransitionKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InteractionRegistryTest {
    private val assetsDir = TestData.project.resolve("app/src/main/assets")

    @Test
    fun individualInteractionJsonFilesParseCleanly() {
        val dir = assetsDir.resolve("interactions")
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }.orEmpty()
        assertTrue(files.size >= 8)
        files.forEach { file ->
            val expectedId = file.nameWithoutExtension
            val cfg = InteractionConfig.fromJson(file.readText(), fallbackId = expectedId)
            assertEquals(expectedId, cfg.id)
            assertTrue(cfg.pressScale in 0.6f..1.2f)
            assertTrue(cfg.durationMs in 30..1000)
            assertTrue(cfg.soundEffect.isNotBlank())
        }
    }

    @Test
    fun individualTransitionJsonFilesMatchTransitionKindCatalog() {
        val dir = assetsDir.resolve("transitions")
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }.orEmpty()
        assertEquals(TransitionKind.entries.size, files.size)
        TransitionKind.entries.forEach { kind ->
            val file = dir.resolve("${kind.id}.json")
            assertTrue("Missing transition json for ${kind.id}", file.isFile)
            val parsed = TransitionMotionConfig.fromJson(file.readText(), fallbackId = kind.id)
            assertEquals(kind.id, parsed.id)
            assertEquals("transition", parsed.category)
            assertEquals(kind.overlap, parsed.overlap)
        }
    }

    @Test
    fun individualAnimationJsonFilesCoverAssetAndPresetMotions() {
        val dir = assetsDir.resolve("animations")
        val assetIds = listOf("intro", "loading", "exporting", "processing_frames")
        assetIds.forEach { id ->
            val file = dir.resolve("$id.json")
            assertTrue("Missing animation json for $id", file.isFile)
            val parsed = AnimationPresetConfig.fromJson(file.readText(), fallbackId = id)
            assertEquals(id, parsed.id)
            assertFalse(parsed.type == "preset")
        }
        Animations.InOut.forEach { motion ->
            val file = dir.resolve("${motion.id}.json")
            assertTrue("Missing in_out animation json for ${motion.id}", file.isFile)
            val parsed = AnimationPresetConfig.fromJson(file.readText(), fallbackId = motion.id)
            assertEquals(motion.id, parsed.id)
            assertEquals("in_out", parsed.category)
        }
        Animations.Loops.forEach { (id, _) ->
            val file = dir.resolve("$id.json")
            assertTrue("Missing loop animation json for $id", file.isFile)
            val parsed = AnimationPresetConfig.fromJson(file.readText(), fallbackId = id)
            assertEquals(id, parsed.id)
            assertEquals("loop", parsed.category)
        }
    }
}
