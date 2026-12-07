package com.fograin.launcher.game

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
                        ControlButton(id = "a", x = -20, y = 9000, w = 1, h = 5000),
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
        assertEquals(ControlLayout.MAX_MARGIN, first.y)
        assertEquals(ControlLayout.MIN_EXTENT, first.w)
        assertEquals(ControlLayout.MAX_EXTENT, first.h)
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
        assertEquals(8, controls.size)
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
    fun anchoredControlsShareOneRightMargin() {
        val controls = ControlLayoutResolver.resolve(
            layout = DefaultControls.layout(),
            viewportWidth = 2400f,
            viewportHeight = 1080f,
            insets = GameInsets(),
            minTouchPx = 144f,
            density = 3f,
        )
        val rightEdge = 2400f
        val rightCluster = listOf("jump", "sneak", "use")
        val margins = rightCluster.map { id ->
            rightEdge - controls.first { it.id == id }.visual.right
        }.distinct()
        assertEquals(1, margins.size, "the right cluster must share one margin")
        assertEquals(60f, margins.first(), 0.01f) // 20 dp at 3x
        assertEquals(
            282f,
            rightEdge - controls.first { it.id == "attack" }.visual.right,
            0.01f,
        ) // one key plus the gap to the left of jump

        val jump = controls.first { it.id == "jump" }
        val sneak = controls.first { it.id == "sneak" }
        val attack = controls.first { it.id == "attack" }
        val use = controls.first { it.id == "use" }
        assertEquals(192f, jump.visual.height, 0.01f) // 64 dp
        assertEquals(192f, attack.visual.height, 0.01f)
        assertEquals(192f, use.visual.height, 0.01f)
        assertEquals(168f, sneak.visual.height, 0.01f) // 56 dp
        assertEquals(24f, sneak.visual.top - jump.visual.bottom, 0.01f) // 8 dp
        assertEquals(30f, jump.visual.top - use.visual.bottom, 0.01f) // 10 dp
        assertEquals(30f, jump.visual.left - attack.visual.right, 0.01f) // 10 dp
        assertEquals(jump.visual.top, attack.visual.top, 0.01f)
    }

    @Test
    fun smallKeycapsGrowTheirTouchTargetWithoutMovingTheVisual() {
        val controls = ControlLayoutResolver.resolve(
            layout = DefaultControls.layout(),
            viewportWidth = 2400f,
            viewportHeight = 1080f,
            insets = GameInsets(),
            minTouchPx = 144f,
            density = 3f,
        )
        val inventory = controls.first { it.id == "inventory" }
        assertEquals(132f, inventory.visual.width, 0.01f) // 44 dp
        assertEquals(144f, inventory.bounds.width, 0.01f) // 48 dp target
        assertEquals(inventory.visual.center.x, inventory.bounds.center.x, 0.01f)
        assertEquals(inventory.visual.center.y, inventory.bounds.center.y, 0.01f)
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
    fun padPositionMapsToOneAxisOrADiagonal() {
        val control = ControlDirection(id = "move", x = 0, y = 0, w = 500, h = 500, deadZone = 20)
        val bounds = Rect(0f, 0f, 400f, 400f)

        val right = ControlLayoutResolver.directionKeys(control, bounds, Offset(400f, 200f))
        assertTrue(right.right)
        assertFalse(right.up || right.down || right.left)

        val upRight = ControlLayoutResolver.directionKeys(control, bounds, Offset(380f, 20f))
        assertTrue(upRight.up && upRight.right)

        val centre = ControlLayoutResolver.directionKeys(control, bounds, Offset(200f, 200f))
        assertFalse(centre.up || centre.down || centre.left || centre.right)
    }

    @Test
    fun capTouchWinsOverTheRadialDeadZone() {
        val control = ControlDirection(id = "move", x = 0, y = 0, w = 500, h = 500, deadZone = 20)
        val bounds = Rect(0f, 0f, 400f, 400f)
        val cap = 400f * ControlLayoutResolver.CAP_FRACTION

        // The inner edge of the up cap is inside the radial dead zone; tapping
        // the visible button must still press W.
        val keys = ControlLayoutResolver.directionKeys(
            control,
            bounds,
            Offset(bounds.center.x, cap - 1f),
        )
        assertTrue(keys.up)
        assertFalse(keys.down || keys.left || keys.right)

        val centre = ControlLayoutResolver.directionKeys(control, bounds, bounds.center)
        assertFalse(centre.up || centre.down || centre.left || centre.right)

        val diagonal = ControlLayoutResolver.directionKeys(control, bounds, Offset(399f, 1f))
        assertTrue(diagonal.up && diagonal.right)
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
