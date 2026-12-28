package com.droidspaces.app.ui.component

import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer

/** Keep the touch area still while the surface gives under the finger. */
@Composable
internal fun Modifier.pressFeedback(source: InteractionSource, downScale: Float = 0.98f): Modifier {
    val pressed by source.collectIsPressedAsState()
    val scale = animateFloatAsState(
        if (pressed) downScale else 1f, MaterialTheme.motionScheme.fastSpatialSpec(), label = "press"
    )
    return graphicsLayer { scaleX = scale.value; scaleY = scale.value }
}

@Composable
internal fun Reveal(visible: Boolean, content: @Composable () -> Unit) {
    val motion = MaterialTheme.motionScheme
    AnimatedVisibility(
        visible,
        enter = expandVertically(motion.defaultSpatialSpec(), expandFrom = Alignment.Top) + fadeIn(motion.defaultEffectsSpec()),
        exit = shrinkVertically(motion.fastEffectsSpec(), shrinkTowards = Alignment.Top) + fadeOut(motion.fastEffectsSpec())
    ) { content() }
}

/** Use this only for discrete changes. Live readings must stay put between samples. */
@Composable
internal fun <T> StatusChange(value: T, modifier: Modifier = Modifier, content: @Composable (T) -> Unit) {
    val motion = MaterialTheme.motionScheme
    AnimatedContent(
        targetState = value,
        modifier = modifier,
        transitionSpec = {
            (slideInVertically(motion.fastSpatialSpec()) { it / 3 } + fadeIn(motion.defaultEffectsSpec()))
                .togetherWith(slideOutVertically(motion.fastEffectsSpec()) { -it / 3 } + fadeOut(motion.fastEffectsSpec()))
                .using(SizeTransform { _, _ -> motion.fastEffectsSpec() })
        },
        contentAlignment = Alignment.CenterStart,
        label = "status"
    ) { current -> content(current) }
}
