package com.fograin.launcher.game

import androidx.compose.ui.geometry.Offset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GameInputRouterTest {

    private class RecordingSink : GameInputSink {
        val keys = mutableListOf<Pair<Int, Boolean>>()
        val mouse = mutableListOf<Pair<Int, Boolean>>()
        val looks = mutableListOf<Offset>()
        val cursors = mutableListOf<Offset>()
        val scrolls = mutableListOf<Float>()
        var chats = 0
        var menus = 0
        var releaseAllCalls = 0

        override fun key(key: Int, pressed: Boolean, mods: Int) {
            keys += key to pressed
        }

        override fun mouse(button: Int, pressed: Boolean) {
            mouse += button to pressed
        }

        override fun char(codepoint: Int) = Unit

        override fun look(dx: Float, dy: Float) {
            looks += Offset(dx, dy)
        }

        override fun cursor(x: Float, y: Float) {
            cursors += Offset(x, y)
        }

        override fun scroll(dx: Float, dy: Float) {
            scrolls += dy
        }

        override fun openChat() {
            chats++
        }

        override fun openMenu() {
            menus++
        }

        override fun toggleGroup(groupId: String) = Unit

        override fun releaseAll() {
            releaseAllCalls++
        }
    }

    private class Fixture(
        var settings: GameSettings = GameSettings(swipeAcceleration = false),
        var captured: Boolean = true,
    ) {
        var clock = 0L
        val sink = RecordingSink()
        val router = GameInputRouter(
            sink = sink,
            settings = { settings },
            isCursorCaptured = { captured },
            now = { clock },
            touchSlopPx = 8f,
        )
        val controls = ControlLayoutResolver.resolve(
            layout = DefaultControls.layout(),
            viewportWidth = 2400f,
            viewportHeight = 1080f,
            insets = GameInsets(),
            minTouchPx = 144f,
        )

        init {
            router.setControls(controls)
            router.viewportWidth = 2400f
        }

        fun bounds(id: String) = controls.first { it.id == id }.bounds
        fun freePosition() = Offset(1200f, 500f)
    }

    @Test
    fun buildModeTapSendsRightClick() {
        val f = Fixture()
        f.router.onDown(1, f.freePosition())
        f.clock = 100
        f.router.onUp(1, f.freePosition())

        assertEquals(
            listOf(GlfwKeys.MOUSE_RIGHT to true, GlfwKeys.MOUSE_RIGHT to false),
            f.sink.mouse,
        )
        assertTrue(f.sink.looks.isEmpty())
    }

    @Test
    fun fightModeTapSendsLeftClick() {
        val f = Fixture(settings = GameSettings(gestureMode = GameSettings.GESTURE_FIGHT))
        f.router.onDown(1, f.freePosition())
        f.clock = 100
        f.router.onUp(1, f.freePosition())
        assertEquals(
            listOf(GlfwKeys.MOUSE_LEFT to true, GlfwKeys.MOUSE_LEFT to false),
            f.sink.mouse,
        )
    }

    @Test
    fun menuTapMovesTheCursorBeforeClicking() {
        val f = Fixture(captured = false)
        val position = f.freePosition()
        f.router.onDown(1, position)
        f.router.onUp(1, position)
        assertTrue(f.sink.cursors.last() == position)
        assertEquals(GlfwKeys.MOUSE_LEFT, f.sink.mouse.first().first)
    }

    @Test
    fun longPressHoldsAttackUntilRelease() {
        val f = Fixture()
        f.router.onDown(1, f.freePosition())
        f.clock = 500
        f.router.tick()
        assertEquals(listOf(GlfwKeys.MOUSE_LEFT to true), f.sink.mouse)

        f.router.onUp(1, f.freePosition())
        assertEquals(
            listOf(GlfwKeys.MOUSE_LEFT to true, GlfwKeys.MOUSE_LEFT to false),
            f.sink.mouse,
        )
    }

    @Test
    fun longPressUseSendsRightMouse() {
        val f = Fixture(
            settings = GameSettings(
                swipeAcceleration = false,
                longPressAction = GameSettings.LONG_PRESS_USE,
            ),
        )
        f.router.onDown(1, f.freePosition())
        f.clock = 500
        f.router.tick()
        assertEquals(GlfwKeys.MOUSE_RIGHT, f.sink.mouse.single().first)
    }

    @Test
    fun movingCancelsLongPressAndLooks() {
        val f = Fixture()
        val start = f.freePosition()
        f.router.onDown(1, start)
        f.clock = 50
        f.router.onMove(1, start + Offset(60f, 0f))
        f.clock = 500
        f.router.tick()
        assertTrue(f.sink.mouse.isEmpty())
        assertEquals(1, f.sink.looks.size)
        assertEquals(60f, f.sink.looks.first().x, 0.001f)

        f.router.onUp(1, start + Offset(60f, 0f))
        assertTrue(f.sink.mouse.isEmpty(), "a drag must not also tap")
    }

    @Test
    fun joystickPressesAndReleasesMovementKeys() {
        val f = Fixture()
        val move = f.bounds("move")
        val center = move.center
        f.router.onDown(1, center)
        assertTrue(f.router.pressed["move"] == true)
        f.router.onMove(1, center + Offset(0f, -move.height * 0.45f))

        val forward = GlfwKeys.key(GlfwKeys.NAME_W)!!
        assertTrue(f.sink.keys.contains(forward to true), "forward should be held")

        f.router.onUp(1, center + Offset(0f, -move.height * 0.45f))
        assertTrue(f.sink.keys.contains(forward to false), "forward should be released")
        assertTrue(f.router.pressed["move"] != true)
    }

    @Test
    fun secondFreeFingerScrollsInsteadOfTapping() {
        val f = Fixture()
        val first = Offset(1200f, 500f)
        val second = Offset(1300f, 500f)
        f.router.onDown(1, first)
        f.router.onDown(2, second)
        f.router.onMove(1, first + Offset(0f, -20f))
        f.router.onMove(2, second + Offset(0f, -40f))
        assertTrue(f.sink.scrolls.isNotEmpty(), "two-finger drag should scroll")

        f.router.onUp(1, first + Offset(0f, -20f))
        f.router.onUp(2, second + Offset(0f, -40f))
        assertTrue(f.sink.mouse.isEmpty(), "scroll must not click")
    }

    @Test
    fun controlAndLookPointersCoexist() {
        val f = Fixture()
        val jump = f.bounds("jump")
        f.router.onDown(1, jump.center)
        val space = GlfwKeys.SPACE
        assertTrue(f.sink.keys.contains(space to true))

        val look = f.freePosition()
        f.router.onDown(2, look)
        f.router.onMove(2, look + Offset(40f, 0f))
        assertTrue(f.sink.looks.isNotEmpty())
        f.router.onUp(2, look + Offset(40f, 0f))

        f.router.onUp(1, jump.center)
        assertTrue(f.sink.keys.contains(space to false))
    }

    @Test
    fun chatControlInvokesTheOverlay() {
        val f = Fixture()
        val chat = f.bounds("chat")
        f.router.onDown(1, chat.center)
        f.router.onUp(1, chat.center)
        assertEquals(1, f.sink.chats)
    }

    @Test
    fun releaseAllReleasesHeldKeysAndNativeState() {
        val f = Fixture()
        f.router.onDown(1, f.bounds("jump").center)
        assertTrue(f.sink.keys.contains(GlfwKeys.SPACE to true))
        f.router.releaseAll()
        assertTrue(f.sink.keys.contains(GlfwKeys.SPACE to false))
        assertEquals(1, f.sink.releaseAllCalls)
        assertTrue(f.router.pressed.isEmpty())
    }

    @Test
    fun leftHalfBlockSuppressesLookButNotTap() {
        val f = Fixture(settings = GameSettings(swipeAcceleration = false, blockLeftHalf = true))
        val start = Offset(200f, 500f)
        f.router.onDown(1, start)
        f.router.onMove(1, start + Offset(60f, 0f))
        f.router.onUp(1, start + Offset(60f, 0f))
        assertTrue(f.sink.looks.isEmpty(), "left half must not turn the view")

        f.router.onDown(2, start)
        f.router.onUp(2, start)
        assertTrue(f.sink.mouse.isNotEmpty(), "a tap still clicks")
    }

    @Test
    fun switchingToScrollReleasesALongPress() {
        val f = Fixture()
        val first = f.freePosition()
        f.router.onDown(1, first)
        f.clock = 500
        f.router.tick()
        assertEquals(GlfwKeys.MOUSE_LEFT to true, f.sink.mouse.first())

        f.router.onDown(2, first + Offset(80f, 0f))
        assertTrue(
            f.sink.mouse.contains(GlfwKeys.MOUSE_LEFT to false),
            "adding a second finger must release a held attack",
        )
    }
}
