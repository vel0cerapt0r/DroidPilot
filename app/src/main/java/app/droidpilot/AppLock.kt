package app.droidpilot

import android.content.Context
import android.util.Base64
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** Stores a salted PIN hash for locking the app. The PIN itself is never saved. */
class AppLockStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("droidpilot_app_lock", Context.MODE_PRIVATE)

    fun isEnabled(): Boolean = prefs.contains("pin_hash") && prefs.contains("pin_salt")

    fun isValidPin(pin: String): Boolean = pin.length in MIN_LENGTH..MAX_LENGTH && pin.all { it.isDigit() }

    fun setPin(pin: String) {
        require(isValidPin(pin)) { "PIN должен состоять из $MIN_LENGTH–$MAX_LENGTH цифр" }
        val salt = ByteArray(16).also(SecureRandom()::nextBytes)
        prefs.edit()
            .putString("pin_salt", Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString("pin_hash", Base64.encodeToString(derive(pin, salt), Base64.NO_WRAP))
            .commit()
    }

    fun verify(pin: String): Boolean {
        if (!isEnabled() || pin.isEmpty()) return false
        val salt = runCatching { Base64.decode(prefs.getString("pin_salt", ""), Base64.NO_WRAP) }.getOrNull() ?: return false
        val expected = runCatching { Base64.decode(prefs.getString("pin_hash", ""), Base64.NO_WRAP) }.getOrNull() ?: return false
        val actual = derive(pin, salt)
        return MessageDigest.isEqual(expected, actual)
    }

    fun disable() {
        prefs.edit().clear().commit()
    }

    private fun derive(pin: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, ITERATIONS, 256)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    companion object {
        const val MIN_LENGTH = 4
        const val MAX_LENGTH = 8
        private const val ITERATIONS = 120_000
    }
}

/** Full-screen PIN prompt shown while the app is locked. */
@Composable
fun AppLockScreen(onUnlock: () -> Unit, modifier: Modifier = Modifier) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val store = remember(context) { AppLockStore(context) }
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("DroidPilot", style = MaterialTheme.typography.headlineMedium)
            Text("Введите PIN, чтобы открыть приложение.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(
                value = pin,
                onValueChange = { value ->
                    pin = value.filter { it.isDigit() }.take(AppLockStore.MAX_LENGTH)
                    error = null
                },
                label = { Text("PIN") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                modifier = Modifier.fillMaxWidth()
            )
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            Button(
                onClick = {
                    if (store.verify(pin)) {
                        pin = ""
                        onUnlock()
                    } else {
                        error = "Неверный PIN"
                        pin = ""
                    }
                },
                enabled = pin.length >= AppLockStore.MIN_LENGTH,
                modifier = Modifier.fillMaxWidth()
            ) { Text("Открыть") }
        }
    }
}
