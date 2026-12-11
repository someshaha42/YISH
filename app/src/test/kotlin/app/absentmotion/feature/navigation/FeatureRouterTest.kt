package app.absentmotion.feature.navigation

import app.absentmotion.TestData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.xml.parsers.DocumentBuilderFactory

class FeatureRouterTest {
    @Test
    fun allFeatureActivitiesAreDeclaredInAndroidManifestWithExportedFalse() {
        val manifest = TestData.project.resolve("app/src/main/AndroidManifest.xml")
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(manifest)
        val nodes = doc.getElementsByTagName("activity")
        val declared = mutableMapOf<String, String>()
        for (i in 0 until nodes.length) {
            val el = nodes.item(i)
            val attrs = el.attributes
            val name = attrs.getNamedItem("android:name")?.nodeValue ?: continue
            val exported = attrs.getNamedItem("android:exported")?.nodeValue ?: "false"
            declared[name] = exported
        }

        val expectedFeatureActivities = listOf(
            ".feature.onboarding.OnboardingActivity",
            ".feature.home.HomeActivity",
            ".feature.settings.SettingsActivity",
            ".feature.about.AboutActivity",
            ".feature.editor.EditorActivity",
            ".feature.export.ExportActivity",
            ".feature.camera.CameraActivity",
        )
        expectedFeatureActivities.forEach { name ->
            assertTrue("Missing Activity in AndroidManifest: $name", name in declared)
            assertEquals("Feature Activity $name must not be exported", "false", declared[name])
        }
    }

    @Test
    fun routeConstantsAreUniqueAndNonBlank() {
        val routes = listOf(
            FeatureRouter.ROUTE_HOME,
            FeatureRouter.ROUTE_ONBOARDING,
            FeatureRouter.ROUTE_SETTINGS,
            FeatureRouter.ROUTE_ABOUT,
            FeatureRouter.ROUTE_EDITOR,
            FeatureRouter.ROUTE_EXPORT,
            FeatureRouter.ROUTE_CAMERA,
        )
        assertTrue(routes.all { it.isNotBlank() })
        assertEquals(routes.size, routes.toSet().size)
    }
}
