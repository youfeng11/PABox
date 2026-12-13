package com.youfeng.pabox.ui.common

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.youfeng.pabox.R

@Composable
internal fun OptionDialog(
    title: String,
    options: List<String>,
    onDismiss: () -> Unit,
    onSelect: (Int) -> Unit,
    selected: Int? = null,
    sections: Map<Int, String> = emptyMap(),
) {
    val colors = MaterialTheme.colorScheme
    val categories = sections.entries.sortedBy { it.key }
    var category by rememberSaveable { mutableIntStateOf(0) }
    Dialog(
        onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(
            Modifier.safeDrawingPadding().padding(horizontal = 20.dp, vertical = 12.dp)
                .widthIn(max = 532.dp).fillMaxWidth().heightIn(max = 620.dp),
            shape = MaterialTheme.shapes.extraLarge,
            color = colors.surfaceContainerHigh,
        ) {
            Column {
                Text(
                    title, Modifier.padding(start = 24.dp, end = 24.dp, top = 20.dp,
                        bottom = if (categories.isEmpty()) 14.dp else 4.dp).semantics { heading() },
                    style = MaterialTheme.typography.headlineSmall,
                )
                if (categories.isNotEmpty()) {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 5.dp)
                            .selectableGroup(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        categories.forEachIndexed { index, (_, name) ->
                            FilterChip(
                                selected = category == index, onClick = { category = index },
                                label = { Text(name, Modifier.fillMaxWidth(), textAlign = TextAlign.Center) },
                                modifier = Modifier.weight(1f).touchTarget(),
                            )
                        }
                    }
                }
                HorizontalDivider(color = colors.outlineVariant)
                AnimatedContent(
                    targetState = category,
                    modifier = Modifier.weight(1f, fill = false),
                    transitionSpec = {
                        (fadeIn(tween(130, delayMillis = 70)) togetherWith fadeOut(tween(90)))
                            .using(SizeTransform { _, _ -> tween(200) })
                    },
                    label = "Settings category",
                ) { section ->
                    val start = categories.getOrNull(section)?.key ?: 0
                    val end = categories.getOrNull(section + 1)?.key ?: options.size
                    val initialItem = if (selected != null && selected in start until end) {
                        (selected - start - 1).coerceAtLeast(0)
                    } else 0
                    val state = rememberLazyListState(initialFirstVisibleItemIndex = initialItem)
                    LazyColumn(
                        if (selected == null) Modifier else Modifier.selectableGroup(),
                        state = state,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        items(end - start, key = { start + it }) { offset ->
                            val index = start + offset
                            val active = index == selected
                            val choose = { if (section == category) onSelect(index) }
                            val action = if (selected == null) {
                                Modifier.clickable(role = Role.Button, onClick = choose)
                            } else {
                                Modifier.selectable(active, role = Role.RadioButton, onClick = choose)
                            }
                            Surface(
                                Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium,
                                color = if (active) colors.primaryContainer else Color.Transparent,
                                contentColor = if (active) colors.onPrimaryContainer else colors.onSurface,
                            ) {
                                ListItem(
                                    headlineContent = { Text(options[index]) },
                                    leadingContent = if (selected != null) {
                                        { RadioButton(active, onClick = null) }
                                    } else null,
                                    trailingContent = if (selected == null) {
                                        { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null) }
                                    } else null,
                                    modifier = Modifier.touchTarget().then(action),
                                    colors = ListItemDefaults.colors(
                                        containerColor = Color.Transparent,
                                        headlineColor = if (active) colors.onPrimaryContainer else colors.onSurface,
                                    ),
                                )
                            }
                        }
                    }
                }
                HorizontalDivider(color = colors.outlineVariant)
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onDismiss, Modifier.touchTarget()) { Text(stringResource(android.R.string.cancel)) }
                }
            }
        }
    }
}
