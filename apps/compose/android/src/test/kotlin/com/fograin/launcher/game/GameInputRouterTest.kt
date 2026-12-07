package com.fograin.launcher.game

import androidx.compose.ui.geometry.Offset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
        var settings: GameSettings = GameSettings(),
        var captured: Boolean = true,
    ) {
        val sink = RecordingSink()
        val router = GameInputRouter(
            sink = sink,
            settings = { settings },
            isCursorCaptured = { captured },
            touchSlopPx = 8f,
        )
        val controls = ControlLayoutResolver.resolve(
            layout = DefaultControls.layout(),
            viewportWidth = 2400f,
            viewportHeight = 1080f,
            insets = GameInsets(),
            minTouchPx = 144f,
            density = 3f,
        )

        init {
            router.setControls(controls)
            router.viewportWidth = 2400f
            router.viewportHeight = 1080f
        }

        fun bounds(id: String) = controls.first { it.id == id }.bounds
        fun freePosition() = Offset(1200f, 500f)
    }

    @Test
    fun gameplayDragTurnsWithoutClicking() {
        val f = Fixture()
        val start = f.freePosition()
        f.router.onDown(1, start)
        f.router.onMove(1, start + Offset(100f, 0f))
        f.router.onUp(1, start + Offset(100f, 0f))

        assertEquals(listOf(Offset(100f, 0f)), f.sink.looks)
        assertTrue(f.sink.mouse.isEmpty(), "looking must not click")
    }

    @Test
    fun gameplayTapDoesNothing() {
        val f = Fixture()
        val position = f.freePosition()
        f.router.onDown(1, position)
        f.router.onUp(1, position)
        assertTrue(f.sink.mouse.isEmpty())
        assertTrue(f.sink.looks.isEmpty())
        assertTrue(f.sink.cursors.isEmpty())
    }

    @Test
    fun menuPressHoldsTheLeftButtonAndFollowsTheFinger() {
        val f = Fixture(captured = false)
        f.router.onDown(1, Offset(800f, 300f))
        assertEquals(listOf(GlfwKeys.MOUSE_LEFT to true), f.sink.mouse)

        f.router.onMove(1, Offset(900f, 320f))
        assertEquals(
            listOf(Offset(800f, 300f), Offset(900f, 320f)),
            f.sink.cursors,
        )
        assertEquals(
            listOf(GlfwKeys.MOUSE_LEFT to true),
            f.sink.mouse,
            "dragging must keep the primary button held",
        )

        f.router.onUp(1, Offset(940f, 330f))
        assertEquals(
            listOf(
                GlfwKeys.MOUSE_LEFT to true,
                GlfwKeys.MOUSE_LEFT to false,
                // A drag that ends on a widget clicks there on release.
                GlfwKeys.MOUSE_LEFT to true,
                GlfwKeys.MOUSE_LEFT to false,
            ),
            f.sink.mouse,
        )
        assertEquals(Offset(940f, 330f), f.sink.cursors.last())
    }

    @Test
    fun menuTapPressesAndReleasesAtTheFinger() {
        val f = Fixture(captured = false)
        val position = Offset(700f, 260f)
        f.router.onDown(1, position)
        f.router.onUp(1, position)

        assertEquals(listOf(position, position), f.sink.cursors)
        assertEquals(
            listOf(GlfwKeys.MOUSE_LEFT to true, GlfwKeys.MOUSE_LEFT to false),
            f.sink.mouse,
        )
    }

    @Test
    fun menuDragLetsASliderFollowTheFinger() {
        val f = Fixture(captured = false)
        val start = Offset(1000f, 600f)
        f.router.onDown(1, start)
        f.router.onMove(1, start + Offset(30f, 0f))
        f.router.onMove(1, start + Offset(90f, 0f))
        f.router.onUp(1, start + Offset(140f, 0f))

        assertEquals(
            listOf(
                GlfwKeys.MOUSE_LEFT to true,
                GlfwKeys.MOUSE_LEFT to false,
                GlfwKeys.MOUSE_LEFT to true,
                GlfwKeys.MOUSE_LEFT to false,
            ),
            f.sink.mouse,
        )
        assertEquals(start + Offset(140f, 0f), f.sink.cursors.last())
    }

    @Test
    fun menuDragClicksAtTheReleasePoint() {
        val f = Fixture(captured = false)
        f.router.onDown(1, Offset(300f, 200f))
        f.router.onMove(1, Offset(800f, 600f))
        f.router.onUp(1, Offset(820f, 610f))

        assertEquals(Offset(820f, 610f), f.sink.cursors.last())
        assertEquals(
            listOf(
                GlfwKeys.MOUSE_LEFT to true,
                GlfwKeys.MOUSE_LEFT to false,
                GlfwKeys.MOUSE_LEFT to true,
                GlfwKeys.MOUSE_LEFT to false,
            ),
            f.sink.mouse,
        )
    }

    @Test
    fun twoFingerScrollLiftsTheMenuPress() {
        val f = Fixture(captured = false)
        val first = Offset(1200f, 500f)
        val second = Offset(1300f, 500f)
        f.router.onDown(1, first)
        assertTrue(f.sink.mouse.contains(GlfwKeys.MOUSE_LEFT to true))

        f.router.onDown(2, second)
        assertEquals(
            listOf(GlfwKeys.MOUSE_LEFT to true, GlfwKeys.MOUSE_LEFT to false),
            f.sink.mouse,
            "scrolling is a different gesture and must not drag a widget",
        )
        f.router.onMove(1, first + Offset(0f, -40f))
        f.router.onMove(2, second + Offset(0f, -80f))
        f.router.onUp(1, first + Offset(0f, -40f))
        f.router.onUp(2, second + Offset(0f, -80f))
        assertTrue(f.sink.scrolls.isNotEmpty())
        assertEquals(
            listOf(GlfwKeys.MOUSE_LEFT to true, GlfwKeys.MOUSE_LEFT to false),
            f.sink.mouse,
            "the lifted press must not be followed by a click",
        )
    }

    @Test
    fun attackCapHoldsTheLeftButton() {
        val f = Fixture()
        val attack = f.bounds("attack")
        f.router.onDown(1, attack.center)
        assertTrue(f.sink.mouse.contains(GlfwKeys.MOUSE_LEFT to true))
        f.router.onUp(1, attack.center)
        assertEquals(
            listOf(GlfwKeys.MOUSE_LEFT to true, GlfwKeys.MOUSE_LEFT to false),
            f.sink.mouse,
        )
    }

    @Test
    fun useCapHoldsTheRightButton() {
        val f = Fixture()
        val use = f.bounds("use")
        f.router.onDown(1, use.center)
        f.router.onUp(1, use.center)
        assertEquals(
            listOf(GlfwKeys.MOUSE_RIGHT to true, GlfwKeys.MOUSE_RIGHT to false),
            f.sink.mouse,
        )
    }

    @Test
    fun attackCapTurnsTheCameraWhileHeld() {
        val f = Fixture()
        val attack = f.bounds("attack")
        f.router.onDown(1, attack.center)
        f.router.onMove(1, attack.center + Offset(120f, 0f))
        assertEquals(listOf(GlfwKeys.MOUSE_LEFT to true), f.sink.mouse)
        assertEquals(120f, f.sink.looks.single().x, 0.001f)

        f.router.onUp(1, attack.center + Offset(120f, 0f))
        assertEquals(
            listOf(GlfwKeys.MOUSE_LEFT to true, GlfwKeys.MOUSE_LEFT to false),
            f.sink.mouse,
        )
    }

    @Test
    fun movementPadTapPressesItsDirectionWithoutDragging() {
        val f = Fixture()
        val move = f.bounds("move")
        val up = Offset(move.center.x, move.top + move.height * 0.12f)
        val w = GlfwKeys.key(GlfwKeys.NAME_W) ?: error("W is not mapped")

        f.router.onDown(1, up)
        assertTrue(f.router.directions["move"]?.up == true)
        assertEquals(listOf(w to true), f.sink.keys)

        f.router.onUp(1, up)
        assertEquals(listOf(w to true, w to false), f.sink.keys)
        assertTrue(f.router.directions["move"]?.up != true)
    }

    @Test
    fun movementPadTapNearTheInnerEdgeStillWalks() {
        val f = Fixture()
        val move = f.bounds("move")
        val innerEdge = Offset(
            move.center.x,
            move.top + move.height * ControlLayoutResolver.CAP_FRACTION - 1f,
        )
        val w = GlfwKeys.key(GlfwKeys.NAME_W) ?: error("W is not mapped")

        f.router.onDown(1, innerEdge)
        assertTrue(f.router.directions["move"]?.up == true)
        assertEquals(listOf(w to true), f.sink.keys)

        f.router.onUp(1, innerEdge)
        assertEquals(w to false, f.sink.keys.last())
    }

    @Test
    fun movementPadDiagonalPressesAndReleasesBothAxes() {
        val f = Fixture()
        val move = f.bounds("move")
        val upRight = Offset(
            move.right - move.width * 0.10f,
            move.top + move.height * 0.10f,
        )
        val w = GlfwKeys.key(GlfwKeys.NAME_W) ?: error("W is not mapped")
        val d = GlfwKeys.key(GlfwKeys.NAME_D) ?: error("D is not mapped")

        f.router.onDown(1, upRight)
        assertTrue(f.router.directions["move"]?.up == true)
        assertTrue(f.router.directions["move"]?.right == true)
        assertEquals(setOf(w, d), f.sink.keys.filter { it.second }.map { it.first }.toSet())

        f.router.onUp(1, upRight)
        assertTrue(f.sink.keys.filter { !it.second }.map { it.first }.toSet().containsAll(setOf(w, d)))
        assertTrue(f.router.directions["move"]?.up != true)
    }

    @Test
    fun movementPadSlidesBetweenDirectionsWithoutLifting() {
        val f = Fixture()
        val move = f.bounds("move")
        val left = Offset(move.left + move.width * 0.12f, move.center.y)
        val right = Offset(move.right - move.width * 0.12f, move.center.y)
        val a = GlfwKeys.key(GlfwKeys.NAME_A) ?: error("A is not mapped")
        val d = GlfwKeys.key(GlfwKeys.NAME_D) ?: error("D is not mapped")

        f.router.onDown(1, left)
        assertEquals(listOf(a to true), f.sink.keys)
        f.router.onMove(1, right)
        assertEquals(listOf(a to true, a to false, d to true), f.sink.keys)
        assertTrue(f.router.directions["move"]?.right == true)

        f.router.onUp(1, right)
        assertEquals(d to false, f.sink.keys.last())
    }

    @Test
    fun jumpPressesAndReleasesSpace() {
        val f = Fixture()
        val jump = f.bounds("jump")
        f.router.onDown(1, jump.center)
        assertTrue(f.sink.keys.contains(GlfwKeys.SPACE to true))
        f.router.onUp(1, jump.center)
        assertTrue(f.sink.keys.contains(GlfwKeys.SPACE to false))
    }

    @Test
    fun sneakTapTogglesAndSecondTapReleases() {
        val f = Fixture()
        val shift = GlfwKeys.LEFT_SHIFT
        val sneak = f.bounds("sneak")
        f.router.onDown(1, sneak.center)
        f.router.onUp(1, sneak.center)

        assertEquals(listOf<Pair<Int, Boolean>>(shift to true), f.sink.keys)
        assertTrue(f.router.toggled["sneak"] == true)

        f.router.onDown(2, sneak.center)
        f.router.onUp(2, sneak.center)
        assertEquals(listOf(shift to true, shift to false), f.sink.keys)
        assertFalse(f.router.toggled["sneak"] == true)
    }

    @Test
    fun slidingOffJumpReleasesItWithoutTapping() {
        val f = Fixture()
        val jump = f.bounds("jump")
        f.router.onDown(1, jump.center)
        assertTrue(f.sink.keys.contains(GlfwKeys.SPACE to true))

        f.router.onMove(1, Offset(1000f, 500f))
        assertTrue(f.sink.keys.contains(GlfwKeys.SPACE to false))
        assertFalse(f.router.pressed["jump"] == true)

        f.router.onUp(1, Offset(1000f, 500f))
        assertEquals(2, f.sink.keys.size)
        assertTrue(f.sink.mouse.isEmpty())
    }

    @Test
    fun twoFingerDragScrolls() {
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
    fun attackAndLookPointersCoexist() {
        val f = Fixture()
        val attack = f.bounds("attack")
        f.router.onDown(1, attack.center)
        assertTrue(f.sink.mouse.contains(GlfwKeys.MOUSE_LEFT to true))

        val look = f.freePosition()
        f.router.onDown(2, look)
        f.router.onMove(2, look + Offset(40f, 0f))
        assertTrue(f.sink.looks.isNotEmpty())
        f.router.onUp(2, look + Offset(40f, 0f))

        f.router.onUp(1, attack.center)
        assertTrue(f.sink.mouse.contains(GlfwKeys.MOUSE_LEFT to false))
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
    fun releaseAllClearsHeldKeysAndLatchedCaps() {
        val f = Fixture()
        val sneak = f.bounds("sneak")
        f.router.onDown(1, sneak.center)
        f.router.onUp(1, sneak.center)
        assertTrue(f.sink.keys.contains(GlfwKeys.LEFT_SHIFT to true))

        f.router.onDown(2, f.bounds("attack").center)
        f.router.releaseAll()

        assertTrue(f.sink.keys.contains(GlfwKeys.LEFT_SHIFT to false))
        assertTrue(f.sink.mouse.contains(GlfwKeys.MOUSE_LEFT to false))
        assertTrue(f.router.toggled.isEmpty())
        assertTrue(f.router.pressed.isEmpty())
        assertEquals(1, f.sink.releaseAllCalls)
    }

    @Test
    fun sensitivityScalesLookDeltas() {
        val f = Fixture(settings = GameSettings(lookSensitivity = 2f))
        val start = f.freePosition()
        f.router.onDown(1, start)
        f.router.onMove(1, start + Offset(50f, 0f))
        assertEquals(100f, f.sink.looks.single().x, 0.001f)
    }
}