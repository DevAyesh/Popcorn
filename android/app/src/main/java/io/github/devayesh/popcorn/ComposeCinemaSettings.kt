package io.github.devayesh.popcorn

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

@Composable
internal fun ComposeCinemaSettings(
    appearance: String, folder: String?, message: String, movieCount: Int, episodeCount: Int,
    savedKey: String?, tmdb: TmdbClient, onAppearance: (String) -> Unit, onChoose: () -> Unit,
    onRefresh: () -> Unit, onKey: (String?) -> Unit
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val scheme = MaterialTheme.typography
    var draft by remember { mutableStateOf("") } // Sensitive typed data must not enter saved instance state.
    var status by remember(savedKey) { mutableStateOf(if (savedKey == null) "No key is saved." else "A key is saved on this device.") }
    var pending by remember { mutableStateOf(false) }
    var rejected by remember { mutableStateOf(false) }
    var active by remember { mutableStateOf(true) }
    DisposableEffect(Unit) { onDispose { active = false } }
    fun test(save: Boolean) {
        val key = TmdbQuery.key(draft) ?: savedKey.takeIf { draft.isBlank() && !save }
        if (key.isNullOrBlank()) {
            rejected = true
            status = "Enter a valid TMDB API key or read access token."
            return
        }
        pending = true
        rejected = false
        status = "Testing connection…"
        tmdb.test(key) { result ->
            if (active) {
                pending = false
                rejected = result.value != true
                status = result.note ?: "TMDB did not respond."
                if (save && result.value == true) {
                    onKey(key)
                    draft = ""
                }
            }
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)) {
        item("title") { Text("Settings", Modifier.semantics { heading() }, style = scheme.headlineMedium) }
        item("appearance") {
            Column {
                SettingsHeading("Appearance")
                Column(Modifier.selectableGroup()) {
                    listOf("system" to "Follow system", "light" to "Light", "dark" to "Dark").forEach { (key, label) ->
                        val selected = (appearance.takeIf { it in setOf("system", "light", "dark") } ?: "system") == key
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .selectable(selected, role = Role.RadioButton) { onAppearance(key) },
                            verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = selected, onClick = null)
                            Spacer(Modifier.width(12.dp))
                            Text(label, style = scheme.bodyLarge)
                        }
                    }
                }
            }
        }
        item("library") {
            Column {
                SettingsHeading("Media library")
                Text(folder ?: "No folder selected", Modifier.padding(top = 7.dp), style = scheme.titleMedium)
                Text(if (movieCount + episodeCount > 0) "$movieCount movies · $episodeCount episodes" else message.ifBlank { "Choose a folder to start browsing." },
                    Modifier.padding(top = 3.dp), color = colors.onSurfaceVariant, style = scheme.bodyMedium)
                Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = onChoose, modifier = Modifier.heightIn(min = 48.dp)) { Text("Change folder") }
                    OutlinedButton(onClick = onRefresh, modifier = Modifier.heightIn(min = 48.dp)) { Text("Refresh library") }
                }
            }
        }
        item("playback") {
            Column {
                SettingsHeading("Playback")
                Text("Use Playback options while watching to adjust subtitles, audio, speed, screen fit and volume.",
                    Modifier.padding(top = 7.dp), style = scheme.bodyMedium, color = colors.onSurfaceVariant)
            }
        }
        item("metadata") {
            Column {
                SettingsHeading("TMDB")
                Text("Optional artwork and ratings. The lookup uses titles and episode numbers, never your video files.",
                    Modifier.padding(top = 7.dp, bottom = 8.dp), style = scheme.bodyMedium, color = colors.onSurfaceVariant)
                OutlinedTextField(value = draft, onValueChange = { draft = it.take(4096) }, modifier = Modifier.fillMaxWidth(),
                    label = { Text("API key or read access token") }, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), singleLine = true, enabled = !pending,
                    isError = rejected && draft.isNotEmpty())
                Text(status, Modifier.padding(top = 7.dp), style = scheme.bodySmall,
                    color = if (rejected) colors.error else colors.onSurfaceVariant)
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    FilledTonalButton(onClick = { test(false) }, enabled = !pending, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Test key") }
                    Button(onClick = { test(true) }, enabled = !pending, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Save key") }
                    TextButton(onClick = { draft = ""; onKey(null); rejected = false; status = "Key removed." },
                        enabled = !pending && savedKey != null, modifier = Modifier.heightIn(min = 48.dp)) { Text("Remove") }
                }
                Text("This product uses the TMDB API but is not endorsed or certified by TMDB.",
                    Modifier.padding(top = 7.dp), style = scheme.bodySmall, color = colors.onSurfaceVariant)
            }
        }
        item("about") {
            Column {
                SettingsHeading("About")
                val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
                Text("Popcorn $version · GPL-3.0", Modifier.padding(top = 7.dp), style = scheme.bodyMedium)
                TextButton(onClick = { runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/DevAyesh/Popcorn")))
                } }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Icon(painterResource(R.drawable.cinema_info), null, Modifier.size(18.dp))
                    Spacer(Modifier.width(7.dp))
                    Text("Source code")
                }
            }
        }
    }
}

@Composable
private fun SettingsHeading(name: String) {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Text(name, Modifier.padding(top = 12.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
}
