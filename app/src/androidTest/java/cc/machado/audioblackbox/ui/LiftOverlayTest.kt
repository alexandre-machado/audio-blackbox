package cc.machado.audioblackbox.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import cc.machado.audioblackbox.ui.theme.LiftOverlayHost
import cc.machado.audioblackbox.ui.theme.LiftTransform
import cc.machado.audioblackbox.ui.theme.liftAboveWindow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** A lifted element is painted outside its clipping parent, and follows it when the parent moves. */
@RunWith(AndroidJUnit4::class)
class LiftOverlayTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun liftedElementEscapesItsClipAndFollowsItsParentWhileHeldStill() {
        val parentX = mutableIntStateOf(0)
        composeRule.setContent {
            LiftOverlayHost(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    // Its own layer, so moving it alone does not redraw what surrounds it.
                    Box(Modifier.offset { IntOffset(parentX.intValue, 0) }.graphicsLayer().size(40.dp).clipToBounds()) {
                        val (restingPlace, drawing) = liftAboveWindow(true) { LiftTransform(Offset(0f, 300f), 0f, 1f) }
                        Box(restingPlace.graphicsLayer { translationY = 300f }.then(drawing).size(40.dp).background(Color.Red))
                    }
                }
            }
        }
        fun colorAt(x: Int, y: Int): Color {
            composeRule.waitForIdle()
            return composeRule.onRoot().captureToImage().toPixelMap()[x, y]
        }
        assertEquals("painted outside the clip", Color.Red, colorAt(10, 310))
        composeRule.runOnIdle { parentX.intValue = 400 }
        assertEquals("painted at the new place", Color.Red, colorAt(410, 310))
        assertEquals("and no longer at the old one", Color.Black, colorAt(10, 310))
    }
}
