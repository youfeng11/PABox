package com.youfeng.pabox.ui.common

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.togetherWith

/** Move the foreground page over a slower background. Start/End follow the layout direction. */
internal fun AnimatedContentTransitionScope<*>.pushPage(): ContentTransform =
    slideIntoContainer(SlideDirection.Start, tween(260)) togetherWith
        slideOutOfContainer(SlideDirection.Start, tween(260)) { it / 4 }

internal fun AnimatedContentTransitionScope<*>.popPage(): ContentTransform =
    slideIntoContainer(SlideDirection.End, tween(220)) { it / 4 } togetherWith
        slideOutOfContainer(SlideDirection.End, tween(220))
