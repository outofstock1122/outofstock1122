package am.myfinance.app.ui.screens

import am.myfinance.core.i18n.tr

import am.myfinance.data.repo.ValidationException
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch

/** Every user action runs through [act]: failures are shown to the user, never silently swallowed. */
abstract class BaseViewModel : ViewModel() {
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages

    fun say(msg: String) { _messages.tryEmit(am.myfinance.core.i18n.tr(msg)) }

    fun act(success: String? = null, block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
                success?.let(::say)
            } catch (e: ValidationException) {
                say(e.message ?: tr("Not allowed"))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                say(tr("Error: %1\$s", e.message ?: e.javaClass.simpleName))
            }
        }
    }
}

@Composable
fun CollectMessages(vm: BaseViewModel, host: SnackbarHostState) {
    LaunchedEffect(vm) { vm.messages.collect { host.showSnackbar(it) } }
}
