package io.github.dgproman.pihome.update

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.dgproman.pihome.hub.Hub
import io.github.dgproman.pihome.hub.HubException
import io.github.dgproman.pihome.hub.OfferedApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.IOException
import java.io.OutputStream

/**
 * Hands Android an APK to install over this app.
 *
 * Android asks the person, and refuses an APK that is not signed with this app's
 * own key, so nothing here can replace the app with anything else.
 */
fun interface AppInstaller {
    /**
     * Give Android the [size] bytes [write] produces, for it to ask and install.
     *
     * Returns once Android has the file; what the person answers comes later, and
     * a successful update ends this process. Fails with whatever [write] throws,
     * or [IOException] when Android would not take the file.
     */
    suspend fun install(
        size: Long,
        write: suspend (OutputStream) -> Unit,
    )
}

/** Whether a newer app can be had from the hub, and where getting it stands. */
sealed interface UpdateState {
    data object None : UpdateState

    data class Available(
        val app: OfferedApp,
        /** The last try failed, and this one may be another. */
        val failed: Boolean = false,
    ) : UpdateState

    data class Downloading(
        val app: OfferedApp,
    ) : UpdateState
}

/**
 * Offers the newer app the hub keeps, and installs it when asked.
 *
 * The hub fetches each release of this app as it comes out, so the phone updates
 * from the hub it already trusts, with no store in between. Asked each time the
 * house comes into view; a hub that offers nothing, or nothing newer, shows
 * nothing, and so does a hub that cannot be asked right now.
 */
class UpdateViewModel(
    private val hub: Hub,
    /** This app's own versionCode. */
    private val installedVersion: Long,
    /** False for a build that no release can be installed over, such as a debug build. */
    private val offers: Boolean,
    private val installer: AppInstaller,
) : ViewModel() {
    private val update = MutableStateFlow<UpdateState>(UpdateState.None)

    val state: StateFlow<UpdateState> = update.asStateFlow()

    suspend fun check() {
        if (!offers || update.value is UpdateState.Downloading) return
        val offered =
            try {
                hub.offeredApp()
            } catch (e: HubException) {
                Log.i(TAG, "could not ask the hub for its app: ${e.kind}")
                return
            }
        val newer = offered?.takeIf { (it.versionCode ?: 0) > installedVersion }
        if (update.value is UpdateState.Downloading) return
        update.value =
            when {
                newer == null -> UpdateState.None
                (update.value as? UpdateState.Available)?.app == newer -> update.value
                else -> UpdateState.Available(newer)
            }
    }

    fun install() {
        val app = (update.value as? UpdateState.Available)?.app ?: return
        update.value = UpdateState.Downloading(app)
        viewModelScope.launch {
            update.value =
                try {
                    installer.install(app.size) { into -> hub.downloadApp(app, into) }
                    // Android takes it from here. Should the person decline, the
                    // offer is still there to accept later.
                    UpdateState.Available(app)
                } catch (e: HubException) {
                    Log.w(TAG, "could not download the app: ${e.kind}", e)
                    UpdateState.Available(app, failed = true)
                } catch (e: IOException) {
                    Log.w(TAG, "Android would not take the app", e)
                    UpdateState.Available(app, failed = true)
                }
        }
    }

    private companion object {
        const val TAG = "AppUpdates"
    }
}
