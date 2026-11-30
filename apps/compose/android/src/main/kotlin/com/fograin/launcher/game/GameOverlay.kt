package com.fograin.launcher.game

import android.os.Debug
import android.view.Surface as AndroidSurface
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.fograin.launcher.generated.FograinTokens
import com.fograin.launcher.platform.CoreLaunchPlan
import com.fograin.launcher.runtime.InputBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * Composition root of the in-game surface.
 *
 * Layers, bottom to top: the `TextureView` owned by the game JVM, the single
 * pointer router, the drawn controls, the virtual cursor, HUD, menu ball,
 * drawers, chat, log, dialogs.
 *
 * The router is fed by one `pointerInput` handler rather than each control, so
 * every pointer has exactly one owner (control, look, or two-finger scroll).
 * Physical mouse/keyboard events are handled by [com.fograin.launcher.GameActivity]
 * before they reach Compose.
 */
@Composable
fun GameOverlay(
    plan: CoreLaunchPlan?,
    ui: GameUiState,
    router: GameInputRouter,
    onSurfaceAvailable: (AndroidSurface) -> Unit,
    onSurfaceDestroyed: () -> Unit,
    onOpenGameMenu: () -> Unit,
    onShareLog: () -> Unit,
    onConfirmExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val currentOnSurfaceAvailable by rememberUpdatedState(onSurfaceAvailable)
    val currentOnSurfaceDestroyed by rememberUpdatedState(onSurfaceDestroyed)

    // Release every held key when an overlay opens; the router also calls this
    // from its own state transitions, but this covers physical input as well.
    LaunchedEffect(ui.gameInputEnabled) {
        if (!ui.gameInputEnabled) router.releaseAll()
    }

    LaunchedEffect(Unit) {
        while (isActive) {
            router.tick()
            delay(16)
        }
    }

    LaunchedEffect(Unit) {
        while (isActive) {
            val mode = InputBridge.cursorMode()
            if (ui.cursorMode != mode) ui.cursorMode = mode
            if (!ui.ready && ui.failureKey == null && InputBridge.isReady()) {
                // The game installed its GLFW callbacks and started polling:
                // this is the first moment controls can actually reach it.
                ui.markRunning()
            }
            val normal = mode == InputBridge.CURSOR_NORMAL
            if (normal) {
                ui.cursorPosition = Offset(InputBridge.cursorX(), InputBridge.cursorY())
            }
            // Cursor mode only needs a slow poll; the position needs to track
            // menu movement smoothly.
            delay(if (normal) 16 else 120)
        }
    }

    LaunchedEffect(Unit) {
        var lastFrames = InputBridge.frameCount()
        while (isActive) {
            delay(1_000)
            val frames = InputBridge.frameCount()
            ui.fps = (frames - lastFrames).coerceAtLeast(0L).toInt()
            lastFrames = frames
            if (ui.settings.showMemory) {
                ui.memoryMb = withContext(Dispatchers.IO) { processMemoryMb() }
            }
        }
    }

    LaunchedEffect(ui.notice) {
        if (ui.notice != null) {
            delay(2_200)
            ui.clearNotice()
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        val widthPx = constraints.maxWidth.toFloat()
        val heightPx = constraints.maxHeight.toFloat()
        val minTouchPx = with(density) { 48.dp.toPx() }
        val insets = GameInsets(
            left = WindowInsets.safeDrawing.getLeft(density, layoutDirection).toFloat(),
            top = WindowInsets.safeDrawing.getTop(density).toFloat(),
            right = WindowInsets.safeDrawing.getRight(density, layoutDirection).toFloat(),
            bottom = WindowInsets.safeDrawing.getBottom(density).toFloat(),
        )
        val controls = remember(ui.layout, widthPx, heightPx, insets, minTouchPx) {
            ControlLayoutResolver.resolve(
                layout = ui.layout,
                viewportWidth = widthPx,
                viewportHeight = heightPx,
                insets = insets,
                minTouchPx = minTouchPx,
            )
        }
        // Hidden controls must not keep an invisible hit area: only gestures
        // remain active when the user hides the touch layer.
        val inputControls = if (ui.settings.showTouchControls) controls else emptyList()
        SideEffect {
            router.setControls(inputControls)
            router.viewportWidth = widthPx
        }
        LaunchedEffect(widthPx, heightPx) {
            InputBridge.setWindowSize(widthPx.toInt(), heightPx.toInt())
        }

        GameSurface(
            onSurfaceAvailable = { currentOnSurfaceAvailable(it) },
            onSurfaceDestroyed = { currentOnSurfaceDestroyed() },
        )

        GameControlLayer(
            controls = controls,
            router = router,
            visible = ui.settings.showTouchControls,
        )

        // The single pointer dispatcher. It ignores physical mouse pointers:
        // those arrive through `dispatchGenericMotionEvent` and pointer capture.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            if (!ui.gameInputEnabled) continue
                            event.changes.forEach { change ->
                                // A control above this layer (menu ball, HUD
                                // log button, drawer) already claimed the
                                // pointer; forwarding it would also turn the
                                // camera while dragging the ball.
                                if (change.isConsumed) return@forEach
                                if (change.type == PointerType.Mouse) return@forEach
                                val id = change.id.value
                                when {
                                    !change.previousPressed && change.pressed ->
                                        router.onDown(id, change.position)

                                    change.previousPressed && !change.pressed ->
                                        router.onUp(id, change.position)

                                    change.pressed ->
                                        router.onMove(id, change.position)
                                }
                                if (change.pressed || change.previousPressed) {
                                    change.consume()
                                }
                            }
                        }
                    }
                },
        )


        GameCursor(
            visible = ui.cursorVisible && ui.gameInputEnabled,
            position = ui.cursorPosition,
        )

        GameHud(
            ui = ui,
            onOpenLog = ui::openLog,
        )

        GameMenuBall(
            ui = ui,
            onTap = { ui.openDrawer(GameDrawer.RIGHT) },
            onLongPress = { ui.openDrawer(GameDrawer.LEFT) },
        )

        GameDrawers(
            ui = ui,
            plan = plan,
            onOpenLog = ui::openLog,
            onOpenGameMenu = onOpenGameMenu,
        )

        GameChatBar(ui = ui)

        GameLogOverlay(
            ui = ui,
            logFile = plan?.logFile,
            onShare = onShareLog,
        )

        GameExitDialog(ui = ui, onConfirm = onConfirmExit)
        GameResetDialog(ui = ui)
        GameFailurePanel(
            ui = ui,
            onOpenLog = ui::openLog,
            onExit = onConfirmExit,
        )

        GameNotice(
            notice = ui.notice,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 64.dp),
        )
    }
}

@Composable
private fun GameSurface(
    onSurfaceAvailable: (AndroidSurface) -> Unit,
    onSurfaceDestroyed: () -> Unit,
) {
    val currentAvailable by rememberUpdatedState(onSurfaceAvailable)
    val currentDestroyed by rememberUpdatedState(onSurfaceDestroyed)
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { context ->
            TextureView(context).apply {
                isOpaque = true
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(
                        surface: android.graphics.SurfaceTexture,
                        width: Int,
                        height: Int,
                    ) {
                        currentAvailable(AndroidSurface(surface))
                    }

                    override fun onSurfaceTextureSizeChanged(
                        surface: android.graphics.SurfaceTexture,
                        width: Int,
                        height: Int,
                    ) = Unit

                    override fun onSurfaceTextureDestroyed(
                        surface: android.graphics.SurfaceTexture,
                    ): Boolean {
                        currentDestroyed()
                        return true
                    }

                    override fun onSurfaceTextureUpdated(
                        surface: android.graphics.SurfaceTexture,
                    ) = Unit
                }
            }
        },
    )
}

private fun processMemoryMb(): Int = try {
    val info = Debug.MemoryInfo()
    Debug.getMemoryInfo(info)
    info.totalPss / 1024
} catch (error: Throwable) {
    0
}
