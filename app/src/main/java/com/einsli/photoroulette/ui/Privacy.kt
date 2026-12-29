package com.einsli.photoroulette.ui

import android.app.Activity
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy

internal fun Activity.authenticate(success: () -> Unit) {
    val methods = BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
    if (getSystemService(BiometricManager::class.java).canAuthenticate(methods) != BiometricManager.BIOMETRIC_SUCCESS) {
        Toast.makeText(this, "请检查系统指纹或锁屏密码设置", Toast.LENGTH_LONG).show()
        return
    }
    BiometricPrompt.Builder(this).setTitle("解锁照片轮盘").setAllowedAuthenticators(methods).build()
        .authenticate(CancellationSignal(), mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                if (!isDestroyed && !isFinishing) success()
            }
        })
}

@Composable
internal fun LockGate(unlock: () -> Unit) {
    Dialog(onDismissRequest = {}, properties = DialogProperties(dismissOnBackPress = false,
        dismissOnClickOutside = false, usePlatformDefaultWidth = false, securePolicy = SecureFlagPolicy.SecureOn)) {
        Surface(Modifier.fillMaxSize()) {
            Column(verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text("照片轮盘已锁定", style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(20.dp))
                Button(onClick = unlock) { Text("使用指纹或锁屏密码解锁") }
            }
        }
    }
}
