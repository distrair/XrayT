package app.xrayt

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.io.File
import kotlin.test.*

@OptIn(ExperimentalComposeUiApi::class, ExperimentalMaterial3ExpressiveApi::class)
class ConnectionMotionTest {
    @Test fun connectionCycle() {
        val state = mutableStateOf(ConnectionState.Disconnected)
        val scene = ImageComposeScene(230, 280) {
            MaterialExpressiveTheme(typography = desktopTypography()) {
                Surface {
                    androidx.compose.foundation.layout.Box(Modifier.padding(vertical = 12.dp)) {
                        ConnectionControls(state.value, false, Modifier.size(196.dp), 14.dp, { PowerIcon() }) {}
                    }
                }
            }
        }
        try {
            var time = 0L
            fun frame(): org.jetbrains.skia.Image {
                time += 16_000_000L
                return scene.render(time)
            }
            fun snapshot() = frame().use { it.encodeToData()!!.bytes }
            val idle = snapshot()
            for (target in ConnectionState.entries.drop(1) + ConnectionState.Disconnected) {
                state.value = target
                repeat(5) { frame().close() }
                val moving = snapshot()
                repeat(40) { frame().close() }
                val settled = snapshot()
                assertFalse(moving.contentEquals(settled), "No motion toward $target")
                File("build/preview-$target.png").writeBytes(settled)
                if (target == ConnectionState.Disconnected) assertTrue(idle.contentEquals(settled), "Button did not return to idle")
            }
        } finally { scene.close() }
    }
}
