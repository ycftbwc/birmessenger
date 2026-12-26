package com.birmessenger.app

import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.birmessenger.core.designsystem.BirLogoMark
import com.birmessenger.core.designsystem.BirSpacing

/**
 * Self-contained Biometric / PIN app lock gate (`androidx.biometric:biometric:1.1.0`).
 */
@Composable
internal fun AppLockGate(
    activity: FragmentActivity,
    hasPin: Boolean,
    biometricEnabled: Boolean,
    onVerifyPin: (String) -> Boolean,
    onUnlocked: () -> Unit,
) {
    var pinInput by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    Surface(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .imePadding()
                    .padding(BirSpacing.XLarge),
            verticalArrangement = Arrangement.spacedBy(BirSpacing.Large, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            BirLogoMark(size = 64.dp)
            Icon(Icons.Outlined.Lock, contentDescription = "BirMessenger locked")
            Text("BirMessenger is locked", style = MaterialTheme.typography.headlineSmall)
            if (biometricEnabled) {
                Button(onClick = { showBiometricPrompt(activity, onUnlocked) { error = it } }) {
                    Text("Unlock with biometrics")
                }
            }
            if (hasPin) {
                OutlinedTextField(
                    value = pinInput,
                    onValueChange = {
                        pinInput = it
                        error = null
                    },
                    label = { Text("Enter PIN") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedButton(
                    onClick = {
                        if (onVerifyPin(pinInput)) {
                            onUnlocked()
                        } else {
                            error = "Incorrect PIN"
                            pinInput = ""
                        }
                    },
                ) {
                    Text("Unlock with PIN")
                }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
}

@Suppress("DEPRECATION")
private fun showBiometricPrompt(
    activity: FragmentActivity,
    onSuccess: () -> Unit,
    onError: (String) -> Unit,
) {
    val executor = ContextCompat.getMainExecutor(activity)
    val prompt =
        BiometricPrompt(
            activity,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    onSuccess()
                }

                override fun onAuthenticationError(
                    errorCode: Int,
                    errString: CharSequence,
                ) {
                    onError(errString.toString())
                }
            },
        )
    val infoBuilder =
        BiometricPrompt.PromptInfo
            .Builder()
            .setTitle("Unlock BirMessenger")
            .setSubtitle("Authenticate to access your encrypted messages")
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        infoBuilder.setAllowedAuthenticators(
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL,
        )
    } else {
        infoBuilder.setDeviceCredentialAllowed(true)
    }
    runCatching { prompt.authenticate(infoBuilder.build()) }
        .onFailure { onError(it.message ?: "Biometric unavailable") }
}
