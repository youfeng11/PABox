package com.youfeng.pabox.ui.common

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.youfeng.pabox.R

/** Scroll behind transparent system bars, leaving the first and last actions reachable at rest. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EdgeToEdgePage(
    title: String? = null,
    onBack: () -> Unit = {},
    alignment: Alignment = Alignment.TopCenter,
    content: @Composable BoxWithConstraintsScope.() -> Unit,
) {
    val background = MaterialTheme.colorScheme.background
    val scroll = rememberScrollState()
    Scaffold(
        containerColor = background,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            if (title != null) {
                TopAppBar(
                    title = { Text(title, Modifier.semantics { heading() }) },
                    navigationIcon = {
                        IconButton(onBack, Modifier.touchTarget()) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.steam_workshop_back))
                        }
                    },
                    windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = background),
                )
            }
        },
    ) { padding ->
        val status = WindowInsets.statusBars
        val navigation = WindowInsets.navigationBars
        BoxWithConstraints(
            Modifier.fillMaxSize()
                .barProtection(scroll, background, if (title == null) status else null, navigation)
                .verticalScroll(scroll)
                .padding(padding)
                .consumeWindowInsets(padding),
            contentAlignment = alignment,
            content = content,
        )
    }
}

// Keep system icons readable only where content is scrolling underneath them.
private fun Modifier.barProtection(
    scroll: ScrollState,
    background: Color,
    status: WindowInsets?,
    navigation: WindowInsets,
) = drawWithCache {
    val top = status?.getTop(this)?.toFloat() ?: 0f
    val bottom = navigation.getBottom(this).toFloat()
    val shade = background.copy(alpha = 0.9f)
    val clear = background.copy(alpha = 0f)
    val topBrush = if (top > 0) Brush.verticalGradient(
        0f to shade, 0.65f to shade, 1f to clear, endY = top * 1.4f,
    ) else null
    val bottomBrush = if (bottom > 0) Brush.verticalGradient(
        0f to clear, 0.35f to shade, 1f to shade, startY = size.height - bottom * 1.4f, endY = size.height,
    ) else null
    onDrawWithContent {
        drawContent()
        if (topBrush != null && scroll.canScrollBackward) drawRect(topBrush)
        if (bottomBrush != null && scroll.canScrollForward) drawRect(bottomBrush)
    }
}
