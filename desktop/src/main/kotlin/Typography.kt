package app.xrayt

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontStyle
import java.awt.Toolkit
import java.io.File

private fun File.setting(section: String, key: String): String? = runCatching {
    useLines { lines ->
        lines.map { it.trim() }
            .dropWhile { it != "[$section]" }.drop(1)
            .takeWhile { !it.startsWith("[") }
            .firstOrNull { it.substringBefore('=').trim() == key }
            ?.substringAfter('=')?.trim()?.trim('"')?.ifBlank { null }
    }
}.getOrNull()

// GTK publishes a Pango description such as "Noto Sans 11". KDE stores a
// comma-separated QFont. Compose supplies the size and weight for each role.
internal fun desktopFontName(config: File, desktop: String, gtkFont: String?): String? {
    if (desktop.split(':').any { it.equals("KDE", ignoreCase = true) }) {
        config.resolve("kdeglobals").setting("General", "font")?.let { return it.substringBefore(',').trim() }
    }
    val gtk = gtkFont?.takeIf { it.isNotBlank() }
        ?: config.resolve("gtk-4.0/settings.ini").setting("Settings", "gtk-font-name")
        ?: config.resolve("gtk-3.0/settings.ini").setting("Settings", "gtk-font-name")
    return gtk?.trim()?.replace(Regex("""\s+\d+(?:\.\d+)?(?:px)?$"""), "")
}

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
internal fun desktopTypography(): Typography {
    val config = System.getenv("XDG_CONFIG_HOME")?.takeIf { it.isNotBlank() }?.let(::File)
        ?: File(System.getProperty("user.home"), ".config")
    val name = desktopFontName(config, System.getenv("XDG_CURRENT_DESKTOP").orEmpty(),
        Toolkit.getDefaultToolkit().getDesktopProperty("gnome.Gtk/FontName") as? String)
    val fonts = FontMgr.default
    val family = name?.replace(Regex("""(?i)(?:\s+(?:regular|normal|medium|bold|italic|light))+$"""), "")
    for (candidate in listOfNotNull(name, family, "sans-serif").distinct()) {
        val face = fonts.matchFamilyStyle(candidate, FontStyle.NORMAL) ?: continue
        return typographyFor(FontFamily(face.use { it.familyName }))
    }
    return Typography()
}

internal fun typographyFor(family: FontFamily): Typography = with(Typography()) {
    fun TextStyle.system() = copy(fontFamily = family)
    Typography(
        displayLarge = displayLarge.system(), displayMedium = displayMedium.system(), displaySmall = displaySmall.system(),
        headlineLarge = headlineLarge.system(), headlineMedium = headlineMedium.system(), headlineSmall = headlineSmall.system(),
        titleLarge = titleLarge.system(), titleMedium = titleMedium.system(), titleSmall = titleSmall.system(),
        bodyLarge = bodyLarge.system(), bodyMedium = bodyMedium.system(), bodySmall = bodySmall.system(),
        labelLarge = labelLarge.system(), labelMedium = labelMedium.system(), labelSmall = labelSmall.system()
    )
}
