package com.fograin.launcher.game

import android.view.Surface as AndroidSurface
import android.view.TextureView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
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
import com.fograin.launcher.platform.CoreLaunchPlan
import com.fograin.launcher.runtime.InputBridge
import com.fograin.launcher.ui.game.GameLaunchScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/**
 * Composition root of the in-game surface.
 *
 * Layers, bottom to top: the `TextureView` owned by the game JVM, the single
 * pointer router, the drawn controls, the virtual cursor, HUD, menu ball,
 * drawers, chat, log, dialogs, and the launch screen while the JVM boots.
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
    instanceName: String,
    versionLine: String,
    onSurfaceAvailable: (AndroidSurface) -> Unit,
    onSurfaceSizeChanged: (Int, Int) -> Unit,
    onSurfaceDestroyed: () -> Unit,
    onOpenGameMenu: () -> Unit,
    onShareLog: () -> Unit,
    onConfirmExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val currentOnSurfaceAvailable by rememberUpdatedState(onSurfaceAvailable)
    val currentOnSurfaceSizeChanged by rememberUpdatedState(onSurfaceSizeChanged)
    val currentOnSurfaceDestroyed by rememberUpdatedState(onSurfaceDestroyed)

    // Release every held key when an overlay opens; the router also calls this
    // from its own state transitions, but this covers physical input as well.
    LaunchedEffect(ui.gameInputEnabled) {
        if (!ui.gameInputEnabled) router.releaseAll()
    }

    LaunchedEffect(Unit) {
        var previousMode = InputBridge.cursorMode()
        while (isActive) {
            val mode = InputBridge.cursorMode()
            if (ui.cursorMode != mode) ui.cursorMode = mode
            if (previousMode != mode && mode == InputBridge.CURSOR_NORMAL) {
                // Entering a menu: start from the middle so a drag has equal
                // room in every direction, and partner the game's own reset.
                router.centerCursor()
            }
            previousMode = mode
            if (!ui.ready && ui.failureKey == null && InputBridge.isReady()) {
                // The game installed its GLFW callbacks and started polling:
                // this is the first moment controls can actually reach it.
                ui.markRunning()
            }
            val normal = mode == InputBridge.CURSOR_NORMAL
            if (normal) {
                ui.cursorPosition = Offset(InputBridge.cursorX(), InputBridge.cursorY())
            }
            // Cursor position needs a smooth refresh in menus; gameplay only
            // polls the mode, and the cursor is hidden there.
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
        val controls = remember(ui.layout, widthPx, heightPx, insets, minTouchPx, density) {
            ControlLayoutResolver.resolve(
                layout = ui.layout,
                viewportWidth = widthPx,
                viewportHeight = heightPx,
                insets = insets,
                minTouchPx = minTouchPx,
                density = density.density,
            )
        }
        // Hidden controls must not keep an invisible hit area: only gestures
        // remain active when the user hides the touch layer. Before the game
        // is ready the launch screen owns the surface, so no cap may receive
        // a stray press.
        val controlsActive = ui.ready && ui.failureKey == null
        val inputControls = if (ui.settings.showTouchControls && controlsActive) {
            controls
        } else {
            emptyList()
        }
        SideEffect {
            router.setControls(inputControls)
            router.viewportWidth = widthPx
            router.viewportHeight = heightPx
        }
        LaunchedEffect(widthPx, heightPx) {
            InputBridge.setWindowSize(widthPx.toInt(), heightPx.toInt())
        }

        GameSurface(
            onSurfaceAvailable = { currentOnSurfaceAvailable(it) },
            onSurfaceSizeChanged = { width, height ->
                currentOnSurfaceSizeChanged(width, height)
            },
            onSurfaceDestroyed = { currentOnSurfaceDestroyed() },
        )

        // Opaque while the JVM boots: the game surface is still black, and a
        // named instance with a stage list is far less alarming than a pill
        // floating on black.
        AnimatedVisibility(
            visible = !ui.ready && ui.failureKey == null,
            enter = fadeIn(tween(120)),
            exit = fadeOut(tween(240)),
        ) {
            GameLaunchScreen(
                instanceName = instanceName,
                versionLine = versionLine,
                stage = ui.stage,
                onExit = ui::requestExit,
            )
        }

        GameControlLayer(
            controls = controls,
            router = router,
            visible = ui.settings.showTouchControls && controlsActive,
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
                            if (!ui.ready || !ui.gameInputEnabled) continue
                            event.changes.forEach { change ->
                                // A control above this layer (menu ball, HUD
                                // drawer) already claimed the pointer;
                                // forwarding it would also turn the camera
                                // while dragging the ball.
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

        GameHud(ui = ui)

        GameMenuBall(
            ui = ui,
            onTap = { ui.openDrawer(GameDrawer.RIGHT) },
            onLongPress = { ui.openDrawer(GameDrawer.LEFT) },
        )

        GameDrawers(
            ui = ui,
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
                .padding(top = 72.dp),
        )
    }
}

@Composable
private fun GameSurface(
    onSurfaceAvailable: (AndroidSurface) -> Unit,
    onSurfaceSizeChanged: (Int, Int) -> Unit,
    onSurfaceDestroyed: () -> Unit,
) {
    val currentAvailable by rememberUpdatedState(onSurfaceAvailable)
    val currentSizeChanged by rememberUpdatedState(onSurfaceSizeChanged)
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
                    ) {
                        currentSizeChanged(width, height)
                    }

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
