package com.fograin.launcher.desktop

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import com.fograin.launcher.settings.ThemeMode
import com.fograin.launcher.ui.game.GameLaunchScreen
import com.fograin.launcher.ui.theme.FograinTheme
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertTrue
import org.jetbrains.skia.EncodedImageFormat

/**
 * The in-game launch screen is the first thing a player sees on Android, so
 * it is rendered at the two shapes it must survive: a landscape phone window
 * (360 dp high) and the desktop reference size.
 *
 * Prints `FOGRAIN_RENDER_PNG=<path>` for each image so the reviewer can look
 * at the actual pixels.
 */
@OptIn(ExperimentalComposeUiApi::class)
class GameLaunchScreenRenderTest {

    @Test
    fun rendersLaunchScreenOnPhoneAndDesktop() {
        listOf(
            "phone-640x360" to (640 to 360),
            "desktop-1120x780" to (1120 to 780),
        ).forEach { (name, size) ->
            val bytes = render(size.first, size.second)
            val output = Files.createTempFile("fograin-m35-launch-$name-", ".png")
            output.toFile().writeBytes(bytes)
            println("FOGRAIN_RENDER_PNG=$output")
            assertTrue(bytes.size > 4_000, "$name rendered suspiciously small (${bytes.size} bytes)")
        }
    }

    private fun render(width: Int, height: Int): ByteArray {
        val scene = ImageComposeScene(width = width, height = height, density = Density(1f)) {
            FograinTheme(themeMode = ThemeMode.DARK) {
                GameLaunchScreen(
                    instanceName = "Fograin 生存",
                    versionLine = "1.20.1 · Fabric 0.16.9",
                    stage = "game.stage.jvm",
                    onExit = {},
                    loaderKind = "fabric",
                )
            }
        }
        return try {
            repeat(3) { index -> scene.render((index + 1) * 100_000_000L) }
            scene.render(400_000_000L).encodeToData(EncodedImageFormat.PNG)?.bytes
                ?: error("PNG encoding failed")
        } finally {
            scene.close()
        }
    }
}
