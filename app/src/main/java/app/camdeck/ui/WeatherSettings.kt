@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.camdeck.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.camdeck.AppState
import app.camdeck.data.AppSettings
import app.camdeck.data.CameraConfig
import app.camdeck.data.Prefs
import app.camdeck.data.WeatherSource
import app.camdeck.info.WeatherAlertPrefs
import app.camdeck.info.WeatherRepository
import kotlinx.coroutines.launch

/**
 * Settings \u2192 Weather: which source, the Google key when Google is chosen, and the US weather alerts switch.
 *
 * Dec 16: Remove (the Google key) asks first, because a saved key can't be shown again; the text uses the theme's type roles.
 */
@Composable
fun WeatherSourceSettings(s: AppSettings) {
    val scope = rememberCoroutineScope()
    val cur by WeatherRepository.state.collectAsState()
    val err by WeatherRepository.error.collectAsState()
    var keyDraft by remember { mutableStateOf("") }
    var confirmRemoveKey by remember { mutableStateOf(false) }
    remember { WeatherAlertPrefs.load(); true }
    val alertsOn by WeatherAlertPrefs.on.collectAsState()

    SettingsCard {
        ChoiceRow("Source", WeatherSource.entries.map { it to it.label }, s.weatherSource) { v ->
            Prefs.update { it.copy(weatherSource = v) }
            scope.launch { WeatherRepository.refresh(Prefs.current) }
        }
        Hint(
            when (s.weatherSource) {
                WeatherSource.NWS -> "The official US forecast from weather.gov, made by the local forecast office. Free, no key. " +
                    "Recommended in the US. It gives rain chances without amounts, so rain shows from a 40% chance. When snow is in the " +
                    "forecast, the expected snow depth is fetched too."
                WeatherSource.GOOGLE -> "Google's AI forecast. Needs a Google Cloud API key with billing turned on. 10,000 calls a month are free; " +
                    "CamDeck uses 3 calls every 20 minutes (about 6,500 a month). Set a quota in the Cloud console (for example 300 a day) so it can never charge you."
                WeatherSource.OPEN_METEO -> "Free computer-model forecast, worldwide. Usually less exact than the other two in the US."
            }
        )
        SwitchRow(
            "Weather alerts (US)",
            "Warnings, watches and advisories from the National Weather Service for your town: a colored line on the weather tile, and the full text in the forecast. One small check with each weather update; works with any source above.",
            alertsOn
        ) { v ->
            WeatherAlertPrefs.set(v)
            scope.launch { WeatherRepository.refresh(Prefs.current) }
        }
        if (s.weatherSource == WeatherSource.GOOGLE) {
            Text(
                if (s.googleWeatherKey.isBlank()) "Google API key: not set" else "Google API key: saved",
                color = Palette.Text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 4.dp)
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    keyDraft, { keyDraft = it.trim(); AppState.touch() },
                    label = { Text("API key") }, singleLine = true, modifier = Modifier.weight(1f),
                    visualTransformation = PasswordVisualTransformation()
                )
                Spacer(Modifier.width(10.dp))
                Button(onClick = {
                    Prefs.update { it.copy(googleWeatherKey = keyDraft) }
                    keyDraft = ""
                    scope.launch { WeatherRepository.refresh(Prefs.current) }
                }, enabled = keyDraft.isNotBlank()) { Text("Save") }
                if (s.googleWeatherKey.isNotBlank()) {
                    Spacer(Modifier.width(6.dp))
                    TextButton(onClick = { confirmRemoveKey = true }) { Text("Remove") }
                }
            }
            Hint(
                "Getting a key: in the Google Cloud console, create a project, link a billing account, enable \"Weather API\" " +
                    "(APIs & Services \u2192 Library), then Credentials \u2192 Create API key. Edit the key and restrict it to the Weather API only. " +
                    "The key stays on this tablet and is left out of settings exports."
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = { scope.launch { WeatherRepository.refresh(Prefs.current) } }) { Text("Refresh now") }
            val shown = cur
            Text(
                when {
                    err != null -> "Last refresh failed: $err"
                    shown != null -> "Showing: ${shown.source}"
                    else -> "Not loaded yet."
                },
                color = if (err != null || shown?.source?.contains("failed") == true) Palette.Warn else Palette.TextDim,
                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f)
            )
        }
    }
    if (confirmRemoveKey) {
        AlertDialog(
            onDismissRequest = { confirmRemoveKey = false },
            title = { Text("Remove the Google weather key?") },
            text = {
                Text(
                    "The saved key is deleted from this tablet and can't be shown again, so keep a copy if you may want it back (it is also in your Google Cloud console). " +
                        "With Google chosen and no key, the weather can't update. Choose another source above, or enter a key again."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmRemoveKey = false
                    Prefs.update { it.copy(googleWeatherKey = "") }
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { confirmRemoveKey = false }) { Text("Cancel") } },
        )
    }
}

/** Camera editor: optional login for cameras that ask for one. */
@Composable
fun CameraLoginFields(c: CameraConfig, onChange: (CameraConfig) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            c.username, { v -> onChange(c.copy(username = v.trim())); AppState.touch() },
            label = { Text("Username (if asked)") }, singleLine = true, modifier = Modifier.weight(1f)
        )
        OutlinedTextField(
            c.password, { v -> onChange(c.copy(password = v)); AppState.touch() },
            label = { Text("Password") }, singleLine = true, modifier = Modifier.weight(1f),
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
        )
    }
    Hint("Leave empty for UniFi Protect links (the token in the link is the login). For other cameras the login is added to the address for you; special characters in the password are fine.")
}
