package app.camdeck.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.camdeck.AppState
import app.camdeck.lights.LightPin

/**
 * Settings \u2192 Always on \u2192 Pin & lock: the PIN that opens "Set Shabbos lighting". It is separate from the Settings PIN above it
 * and from the Zemer music PIN. Settings itself is behind the Settings PIN, so a forgotten lighting PIN is simply set again here.
 * Placed inside the Pin & lock card.
 */
@Composable
fun LightPinSettings() {
    val context = LocalContext.current
    remember { LightPin.init(context); true }
    val saved by LightPin.state.collectAsState()
    var draft by remember { mutableStateOf("") }
    Text(
        if (saved.hasPin) "Lighting PIN: set (${saved.length} digits)" else "Lighting PIN: not set",
        color = Palette.Text, fontSize = 15.sp, modifier = Modifier.padding(top = 8.dp)
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            draft, { v -> draft = v.filter { it.isDigit() }.take(8); AppState.touch() },
            label = { Text("New lighting PIN (4\u20138 digits)") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(10.dp))
        Button(onClick = {
            if (LightPin.setPin(draft)) {
                draft = ""
                Toast.makeText(context, "Lighting PIN saved", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, "Couldn't save the lighting PIN", Toast.LENGTH_LONG).show()
            }
        }, enabled = draft.length >= 4) { Text(if (saved.hasPin) "Change" else "Set") }
        if (saved.hasPin) {
            Spacer(Modifier.width(6.dp))
            TextButton(onClick = {
                LightPin.clear()
                Toast.makeText(context, "Lighting PIN removed", Toast.LENGTH_SHORT).show()
            }) { Text("Remove") }
        }
    }
    Hint(
        if (saved.hasPin) "Opens Set Shabbos lighting. The Settings PIN no longer opens the lights. It stays on this tablet, is kept only as a scrambled copy and isn't included in settings exports."
        else "Opens Set Shabbos lighting. Until you set one, the lights still ask for the Settings PIN, so nothing stops working."
    )
}
