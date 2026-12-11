package app.absentmotion

import org.junit.Assume.assumeTrue
import java.io.File

object TestData {
    val project: File = generateSequence(File(System.getProperty("user.dir") ?: ".").absoluteFile) { it.parentFile }
        .firstOrNull { File(it, "app/src/main").isDirectory }
        ?: error("No app/src/main above ${System.getProperty("user.dir")}")

    val root: File get() = File(project, "testdata")

    val hasScenes: Boolean get() = File(root, "scenes").isDirectory

    fun scene(name: String): File {
        val file = File(root, "scenes/$name.xml")
        assumeTrue("Optional fixture missing: ${file.path}", file.isFile)
        return file
    }

    val scenes: List<File>
        get() {
            assumeTrue("Optional fixture directory missing: ${File(root, "scenes").path}", hasScenes)
            return File(root, "scenes").listFiles { f -> f.extension == "xml" }!!.sortedBy { it.name }
        }
}
