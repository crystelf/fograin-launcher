package com.fograin.launcher.game

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlinx.serialization.json.Json
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ControlLayoutTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Test
    fun defaultLayoutRoundTripsThroughJson() {
        val layout = DefaultControls.layout().normalized()
        val encoded = json.encodeToString(ControlLayout.serializer(), layout)
        val decoded = json.decodeFromString(ControlLayout.serializer(), encoded)
        assertEquals(layout, decoded.normalized())
        assertTrue(encoded.contains("\"type\":\"button\""))
        assertTrue(encoded.contains("\"type\":\"direction\""))
        assertTrue(encoded.contains("\"type\":\"key\""))
    }

    @Test
    fun normalizationClampsAndDropsDuplicates() {
        val layout = ControlLayout(
            groups = listOf(
                ControlGroup(
                    id = "g",
                    name = "g",
                    controls = listOf(
                        ControlButton(id = "a", x = -20, y = 2000, w = 1, h = 5000),
                        ControlButton(id = "a", x = 1, y = 1, w = 100, h = 100),
                        ControlDirection(
                            id = "b",
                            x = 500,
                            y = 500,
                            w = 100,
                            h = 100,
                            deadZone = 200,
                        ),
                    ),
                ),
                ControlGroup(id = "", name = "empty"),
            ),
        ).normalized()

        assertEquals(1, layout.groups.size)
        assertEquals(2, layout.groups.first().controls.size)
        val first = layout.groups.first().controls.first()
        assertEquals(0, first.x)
        assertEquals(1000, first.y)
        assertEquals(ControlLayout.MIN_EXTENT, first.w)
        assertEquals(1000, first.h)
    }

    @Test
    fun touchTargetsStayInsideTheSafeArea() {
        val controls = ControlLayoutResolver.resolve(
            layout = DefaultControls.layout(),
            viewportWidth = 2400f,
            viewportHeight = 1080f,
            insets = GameInsets(left = 100f, right = 120f, top = 40f, bottom = 30f),
            minTouchPx = 144f,
        )
        assertEquals(7, controls.size)
        controls.forEach { resolved ->
            assertTrue(
                resolved.bounds.left >= 100f - 0.01f,
                "${resolved.id} left ${resolved.bounds.left}",
            )
            assertTrue(
                resolved.bounds.right <= 2400f - 120f + 0.01f,
                "${resolved.id} right ${resolved.bounds.right}",
            )
            assertTrue(resolved.bounds.top >= 40f - 0.01f)
            assertTrue(resolved.bounds.bottom <= 1080f - 30f + 0.01f)
            assertTrue(resolved.bounds.width >= 144f - 0.01f)
            assertTrue(resolved.bounds.height >= 144f - 0.01f)
        }
    }

    @Test
    fun hitTestPrefersTheTopmostControl() {
        val controls = listOf(
            ResolvedControl(
                ControlButton(id = "under", x = 0, y = 0, w = 1000, h = 1000),
                Rect(0f, 0f, 500f, 500f),
            ),
            ResolvedControl(
                ControlButton(id = "over", x = 0, y = 0, w = 1000, h = 1000),
                Rect(100f, 100f, 400f, 400f),
            ),
        )
        assertEquals("over", ControlLayoutResolver.hitTest(controls, Offset(200f, 200f))?.id)
        assertEquals("under", ControlLayoutResolver.hitTest(controls, Offset(450f, 450f))?.id)
        assertEquals(null, ControlLayoutResolver.hitTest(controls, Offset(600f, 600f)))
    }

    @Test
    fun deadZoneAndAxesAreRescaled() {
        val control = ControlDirection(id = "move", x = 0, y = 0, w = 500, h = 500, deadZone = 20)
        val bounds = Rect(0f, 0f, 400f, 400f)

        assertEquals(Offset.Zero, ControlLayoutResolver.axes(control, bounds, Offset(200f, 200f)))
        // 30 px of 200 px radius is inside the 20 % (40 px) dead zone.
        assertEquals(
            Offset.Zero,
            ControlLayoutResolver.axes(control, bounds, Offset(230f, 200f)),
        )
        val full = ControlLayoutResolver.axes(control, bounds, Offset(400f, 200f))
        assertEquals(1f, full.x, 0.001f)
        assertEquals(0f, full.y, 0.001f)
        assertTrue(ControlLayoutResolver.directionKeys(full).right)
        assertTrue(
            ControlLayoutResolver.directionKeys(Offset(-0.8f, -0.8f)).left,
        )
    }

    @Test
    fun knobOffsetIsClampedToTheRadius() {
        val control = ControlDirection(id = "move", x = 0, y = 0, w = 500, h = 500)
        val bounds = Rect(0f, 0f, 400f, 400f)
        val knob = ControlLayoutResolver.knobOffset(control, bounds, Offset(1000f, 200f))
        assertTrue(abs(knob.x - 200f) < 0.01f)
        assertTrue(abs(knob.y) < 0.01f)
    }

    @Test
    fun swipeAccelerationBoostsFastMovesOnly() {
        val slow = ControlLayoutResolver.lookFactor(2f, 1f, accelerate = true)
        val fast = ControlLayoutResolver.lookFactor(60f, 1f, accelerate = true)
        val off = ControlLayoutResolver.lookFactor(60f, 1f, accelerate = false)
        assertTrue(fast > slow)
        assertEquals(1f, off, 0.001f)
        // The clamp keeps extreme events bounded.
        assertTrue(ControlLayoutResolver.lookFactor(10_000f, 3f, true) < 6f)
    }

    @Test
    fun visibleControlsHonourGroupAndControlVisibility() {
        val layout = ControlLayout(
            groups = listOf(
                ControlGroup(
                    id = "hidden",
                    name = "hidden",
                    visible = false,
                    controls = listOf(ControlButton(id = "a", x = 0, y = 0, w = 100, h = 100)),
                ),
                ControlGroup(
                    id = "shown",
                    name = "shown",
                    controls = listOf(
                        ControlButton(id = "b", x = 0, y = 0, w = 100, h = 100),
                        ControlButton(
                            id = "c",
                            x = 0,
                            y = 0,
                            w = 100,
                            h = 100,
                            visibility = ControlVisibility.HIDDEN,
                        ),
                    ),
                ),
            ),
        )
        val visible = layout.visibleControls().map { it.control.id }
        assertEquals(listOf("b"), visible)
        assertNotNull(layout.group("shown"))
    }
}
