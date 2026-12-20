package io.github.devayesh.popcorn

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

@Composable
internal fun CinemaPlaybackPreferences(preferences: PlaybackPreferences) {
    var autoNext by remember(preferences) { mutableStateOf(preferences.autoNext) }
    var defaultFit by remember(preferences) { mutableIntStateOf(preferences.defaultFit) }
    var orientation by remember(preferences) { mutableIntStateOf(preferences.orientation) }
    Column {
        PlaybackChoice("Default video fit", listOf("Fit", "Zoom / Crop", "Stretch", "Original size"), defaultFit) {
            preferences.defaultFit = it
            defaultFit = it
        }
        PlaybackChoice("Default orientation", listOf("Follow device", "Portrait", "Landscape"), orientation) {
            preferences.orientation = it
            orientation = it
        }
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(autoNext, role = Role.Switch) {
            preferences.autoNext = it
            autoNext = it
        }, verticalAlignment = Alignment.CenterVertically) {
            Text("Auto-play next local episode", Modifier.weight(1f).padding(end = 8.dp),
                style = MaterialTheme.typography.bodyMedium)
            Switch(checked = autoNext, onCheckedChange = null)
        }
    }
}

@Composable
private fun PlaybackChoice(label: String, choices: List<String>, value: Int, onSelect: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Column {
        TextButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text("$label: ${choices.getOrElse(value) { choices.first() }}", modifier = Modifier.fillMaxWidth())
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            choices.forEachIndexed { index, title ->
                DropdownMenuItem(text = { Text(title) }, onClick = { onSelect(index); expanded = false })
            }
        }
    }
}
