package app.clearsms.ui.theme

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

/**
 * One typeface, everywhere. Allo carries the whole interface; the only
 * permitted references to another family are the four Allo cuts inside
 * [AlloFontFamily]. This catches a stray `FontFamily.Monospace` or a
 * platform-serif heading added later, which would quietly break the one-
 * voice rule the redesign is built on.
 */
class AlloTypefaceConventionTest {
    private val srcRoot = File("src/main/kotlin/app/clearsms")

    @Test
    fun `no source file names a platform font family`() {
        val offenders =
            srcRoot
                .walkTopDown()
                .filter { it.extension == "kt" }
                .filter { file ->
                    val text = file.readText()
                    listOf("FontFamily.Serif", "FontFamily.SansSerif", "FontFamily.Monospace", "FontFamily.Cursive")
                        .any(text::contains)
                }.map { it.relativeTo(srcRoot).path }
                .toList()
        assertThat(offenders).isEmpty()
    }

    @Test
    fun `every typography role uses Allo`() {
        val type = File(srcRoot, "ui/theme/Type.kt").readText()
        // All 15 Material roles are overridden; a role left at its default
        // would fall back to the platform sans.
        val roles =
            listOf(
                "displayLarge",
                "displayMedium",
                "displaySmall",
                "headlineLarge",
                "headlineMedium",
                "headlineSmall",
                "titleLarge",
                "titleMedium",
                "titleSmall",
                "bodyLarge",
                "bodyMedium",
                "bodySmall",
                "labelLarge",
                "labelMedium",
                "labelSmall",
            )
        roles.forEach { role -> assertThat(type).contains("$role =\n") }
        assertThat(type.split("fontFamily = AlloFontFamily").size - 1).isEqualTo(roles.size)
    }

    @Test
    fun `the notification layouts ask for Allo too`() {
        val layouts = File("src/main/res/layout").listFiles { file -> file.name.startsWith("notification_") }.orEmpty()
        assertThat(layouts).isNotEmpty()
        layouts.forEach { layout ->
            val text = layout.readText()
            val families = Regex("""android:fontFamily="([^"]+)"""").findAll(text).map { it.groupValues[1] }.toSet()
            assertThat(families).isNotEmpty()
            assertThat(families.all { it.startsWith("@font/allo_") }).isTrue()
        }
    }
}
