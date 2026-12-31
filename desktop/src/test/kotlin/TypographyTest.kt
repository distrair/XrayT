package app.xrayt

import androidx.compose.material3.Typography
import androidx.compose.ui.text.font.FontFamily
import java.nio.file.Files
import kotlin.test.*

class TypographyTest {
    @Test fun desktopSettings() {
        val dir = Files.createTempDirectory("xrayt-font").toFile()
        try {
            assertNull(desktopFontName(dir, "", null))
            dir.resolve("kdeglobals").writeText("[General]\nfont=Noto Sans,10,-1,5,50,0\n")
            assertEquals("Noto Sans", desktopFontName(dir, "KDE", "Other 11"))
            assertEquals("Source Sans 3", desktopFontName(dir, "GNOME", "Source Sans 3 10.5"))
            dir.resolve("gtk-3.0").mkdir()
            dir.resolve("gtk-3.0/settings.ini").writeText("[Settings]\ngtk-font-name = Ubuntu Sans 11\n")
            assertEquals("Ubuntu Sans", desktopFontName(dir, "XFCE", null))
        } finally { dir.deleteRecursively() }
    }

    @Test fun preserveTypeScale() {
        val base = Typography()
        val actual = typographyFor(FontFamily.Serif)
        assertEquals(base.headlineSmall.copy(fontFamily = FontFamily.Serif), actual.headlineSmall)
        assertEquals(base.bodyMedium.copy(fontFamily = FontFamily.Serif), actual.bodyMedium)
        assertEquals(base.labelLarge.copy(fontFamily = FontFamily.Serif), actual.labelLarge)
    }
}
