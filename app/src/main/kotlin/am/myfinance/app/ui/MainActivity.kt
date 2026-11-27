package am.myfinance.app.ui

import am.myfinance.core.i18n.tr

import am.myfinance.app.R
import am.myfinance.app.ui.common.LocalRegional
import am.myfinance.data.repo.AppPreferences
import am.myfinance.data.repo.SettingsRepository
import am.myfinance.data.repo.ThemeMode
import am.myfinance.ui.theme.MyFinanceTheme
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.activity.viewModels
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

@HiltViewModel
class AppViewModel @Inject constructor(settings: SettingsRepository) : ViewModel() {
    val prefs: StateFlow<AppPreferences?> = settings.preferences.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    /** Locked until biometric auth succeeds (only when the lock is enabled). */
    val unlocked = MutableStateFlow(false)
    var backgroundedAt: Long = 0
}

@AndroidEntryPoint
class MainActivity : AppCompatActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val startRoute = intent.getStringExtra(EXTRA_ROUTE)
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) { vm.backgroundedAt = SystemClock.elapsedRealtime() }
            override fun onStart(owner: LifecycleOwner) {
                val p = vm.prefs.value ?: return
                if (p.biometricLock && vm.backgroundedAt > 0 && SystemClock.elapsedRealtime() - vm.backgroundedAt > p.lockTimeoutSeconds * 1000L) vm.unlocked.value = false
            }
        })
        setContent {
            val prefs by vm.prefs.collectAsStateWithLifecycle()
            val unlocked by vm.unlocked.collectAsStateWithLifecycle()
            val p = prefs ?: return@setContent
            val dark = when (p.themeMode) { ThemeMode.SYSTEM -> isSystemInDarkTheme(); ThemeMode.DARK -> true; ThemeMode.LIGHT -> false }
            MyFinanceTheme(darkTheme = dark, dynamicColor = p.dynamicColor) {
                CompositionLocalProvider(LocalRegional provides p.regional) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        if (p.biometricLock && !unlocked) {
                            LockScreen { authenticate() }
                            LaunchedEffect(Unit) { authenticate() }
                        } else {
                            MyFinanceNavHost(startDestination = if (p.onboardingDone) "dashboard" else "onboarding", deepLink = startRoute)
                        }
                    }
                }
            }
        }
    }

    private fun authenticate() {
        val mgr = BiometricManager.from(this)
        val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        if (mgr.canAuthenticate(authenticators) != BiometricManager.BIOMETRIC_SUCCESS) {
            // No biometrics/credential enrolled: do not lock the user out of their own data.
            vm.unlocked.value = true; return
        }
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { vm.unlocked.value = true }
        })
        prompt.authenticate(BiometricPrompt.PromptInfo.Builder().setTitle(getString(R.string.unlock)).setAllowedAuthenticators(authenticators).build())
    }

    companion object { const val EXTRA_ROUTE = "route" }
}

@androidx.compose.runtime.Composable
private fun LockScreen(onUnlock: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Filled.Lock, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(16.dp))
        Text(tr("MyFinance"), style = MaterialTheme.typography.headlineMedium)
        Button(onClick = onUnlock, modifier = Modifier.padding(top = 24.dp)) { Text(stringResource(R.string.unlock)) }
    }
}
