package pl.u8cat.arctern.ui

import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.EnterExitState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection

/**
 * A tab's screen in the NavHost. While it is being left it still fades out, but takes no touches: they go to the tab
 * coming in, which can lie underneath it. Going to the Dashboard pops the other tab, and in a pop Navigation draws the
 * screen being left above the new one; and a tab chosen again while it is still fading out is the same screen, which
 * AnimatedContent keeps at the layer it had when it first came in.
 */
@Composable
internal fun AnimatedContentScope.TabScreen(content: @Composable () -> Unit) {
    val leaving by remember { derivedStateOf { transition.targetState == EnterExitState.PostExit } }
    val picture = rememberGraphicsLayer()
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                // While leaving, clipped to nothing, so no touch lands on it...
                .graphicsLayer {
                    clip = leaving
                    shape = if (leaving) Nowhere else RectangleShape
                }
                .drawWithContent {
                    picture.record { this@drawWithContent.drawContent() }
                    if (!leaving) drawLayer(picture)
                },
        ) { content() }
        // ...and drawn from here instead, where there is nothing to touch.
        Spacer(Modifier.matchParentSize().drawBehind { if (leaving) drawLayer(picture) })
    }
}

/** A shape without area. */
private val Nowhere = object : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density) = Outline.Rectangle(Rect.Zero)
}
