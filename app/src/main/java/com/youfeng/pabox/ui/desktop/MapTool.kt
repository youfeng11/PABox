package com.youfeng.pabox.ui.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.youfeng.pabox.R
import com.youfeng.pabox.ui.common.OptionDialog

internal enum class MapTool(val title: Int, val prompt: Int) {
    CancelJobs(R.string.map_cancel_jobs, R.string.map_jobs_prompt),
    Draw(R.string.map_draw, R.string.map_draw_prompt),
    Erase(R.string.map_erase, R.string.map_erase_prompt),
    Inspect(R.string.map_inspect, R.string.map_inspect_prompt),
    Move(R.string.map_move, R.string.map_move_prompt),
    MultiSelect(R.string.map_multiselect, R.string.map_move_multi_prompt);

    val usesPointer get() = this == Draw || this == Erase || this == Inspect
}

@Composable
internal fun MapToolPicker(canDrawRoutes: Boolean, onPick: (MapTool) -> Unit, onDismiss: () -> Unit) {
    val options = MapTool.entries.filter {
        when (it) {
            MapTool.Draw, MapTool.Erase -> canDrawRoutes
            MapTool.Move, MapTool.MultiSelect -> false
            else -> true
        }
    }
    OptionDialog(
        stringResource(R.string.map_tools), options.map { stringResource(it.title) },
        onDismiss, { onDismiss(); onPick(options[it]) },
    )
}

@Composable
internal fun MapToolHint(tool: MapTool, selectedStaff: Int, staffMultiselect: Boolean, onPick: (MapTool?) -> Unit, modifier: Modifier) {
    Surface(
        modifier,
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.97f),
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val prompt = if (tool == MapTool.Move) {
                stringResource(if (staffMultiselect) R.string.map_move_multi_prompt else tool.prompt, selectedStaff)
            } else stringResource(tool.prompt)
            Text(prompt, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f, false))
            if (tool == MapTool.Move) {
                FilterChip(
                    selected = staffMultiselect,
                    onClick = { onPick(MapTool.MultiSelect) },
                    label = { Text(stringResource(R.string.map_multiselect)) },
                )
            }
            TextButton(onClick = { onPick(null) }) {
                Text(stringResource(if (tool == MapTool.Move) R.string.map_deselect else R.string.map_exit))
            }
        }
    }
}
