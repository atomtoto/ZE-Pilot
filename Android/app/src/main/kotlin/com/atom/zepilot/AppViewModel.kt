package com.atom.zepilot

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.atom.zepilot.core.AdapterCatalog
import com.atom.zepilot.core.DefinitionError
import com.atom.zepilot.core.RecordingStore
import com.atom.zepilot.core.VehicleDefinition
import com.atom.zepilot.model.Accent
import com.atom.zepilot.model.AdapterChoice
import com.atom.zepilot.model.AppModel
import com.atom.zepilot.model.AppSettings
import com.atom.zepilot.transport.AndroidTransports
import com.atom.zepilot.transport.BluetoothAvailability
import com.atom.zepilot.transport.BluetoothRadio
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Loads the app, keeps it when the screen turns, and tells it whether it is on screen. */
class AppViewModel(application: Application) : AndroidViewModel(application) {
    sealed interface State {
        data object Loading : State
        class Ready(val model: AppModel, val radio: BluetoothRadio) : State

        /** The files of the app cannot be read. */
        data object Damaged : State
    }

    var state: State by mutableStateOf(State.Loading)
        private set

    /** Outlives the view model by the time it takes to close the connection. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val process: Lifecycle get() = ProcessLifecycleOwner.get().lifecycle
    private var isStarted = false

    private val observer = object : DefaultLifecycleObserver {
        override fun onStart(owner: LifecycleOwner) {
            model?.enterForeground()
        }

        override fun onStop(owner: LifecycleOwner) {
            model?.enterBackground()
        }
    }

    private val model: AppModel? get() = (state as? State.Ready)?.model

    val accent: Accent get() = model?.settings?.accent ?: Accent.BLUE

    init {
        process.addObserver(observer)
    }

    /** Only the first call counts: the activity makes one each time it is created. */
    fun start(options: LaunchOptions) {
        if (isStarted) return
        isStarted = true
        scope.launch {
            val files = withContext(Dispatchers.IO) { readFiles() }
            if (files == null) {
                state = State.Damaged
                return@launch
            }
            val ready = makeModel(files)
            state = ready
            if (!process.currentState.isAtLeast(Lifecycle.State.STARTED)) ready.model.enterBackground()
            open(ready, options)
        }
    }

    private class Files(val definition: VehicleDefinition, val adapters: AdapterCatalog, val settings: SharedPreferences)

    private fun readFiles(): Files? {
        val context = getApplication<Application>()
        fun asset(name: String) = context.assets.open(name).bufferedReader().use { it.readText() }
        return try {
            Files(
                VehicleDefinition.decode(asset("kangoo-ze.json")),
                AdapterCatalog.decode(asset("adapters.json")),
                // Asking for something waits until the file is read, which must not happen on the main thread.
                context.getSharedPreferences("settings", Context.MODE_PRIVATE).also { it.contains("") },
            )
        } catch (_: DefinitionError) {
            null
        } catch (_: IOException) {
            null
        }
    }

    private fun makeModel(files: Files): State.Ready {
        val context = getApplication<Application>()
        val radio = BluetoothRadio(context)
        val model = AppModel(
            definition = files.definition,
            adapters = files.adapters,
            settings = AppSettings(files.settings),
            recordings = RecordingStore(context.filesDir.resolve("recordings"), files.definition),
            transports = AndroidTransports(context, radio, files.adapters),
            scope = scope,
            engineScope = CoroutineScope(scope.coroutineContext + Dispatchers.Default),
        )
        return State.Ready(model, radio)
    }

    private fun open(ready: State.Ready, options: LaunchOptions) {
        val model = ready.model
        val settings = model.settings
        options.accent?.let { settings.accent = it }
        options.variantId?.let(model.definition::variant)?.let(model::change)
        if (options.demo != null) {
            model.skipWelcome()
            model.connect(AdapterChoice.Demo(options.demo))
            return
        }
        val adapter = settings.lastAdapter ?: return
        // A request for Bluetooth out of nowhere would surprise: the owner opens the connection for that.
        val isReachable = adapter !is AdapterChoice.Bluetooth || ready.radio.availability.value == BluetoothAvailability.READY
        if (settings.connectsAutomatically && isReachable) model.connect(adapter)
    }

    override fun onCleared() {
        process.removeObserver(observer)
        val ready = state as? State.Ready
        ready?.radio?.close()
        scope.launch {
            ready?.model?.close()
            scope.cancel()
        }
    }
}
