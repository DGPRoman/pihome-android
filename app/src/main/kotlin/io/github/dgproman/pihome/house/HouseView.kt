package io.github.dgproman.pihome.house

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.dgproman.pihome.hub.HubAddress
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/** How the house screen shows the house. */
enum class HouseView {
    /** Each part of the house as a list. */
    LIST,

    /** The relays and sensors on the house plan. */
    PLAN,
}

/** The view the person chose, on the hub it was chosen on. */
data class HouseViewChoice(
    /** The hub's origin, so a choice made on one hub is not applied to another. */
    val hub: String,
    val view: HouseView,
)

/** Where the chosen view is kept. Tests keep it in memory. */
interface HouseViewChoices {
    val choice: Flow<HouseViewChoice?>

    suspend fun choose(choice: HouseViewChoice)
}

/** Where the choice lives. Not a secret, and like everything here excluded from backups. */
val Context.houseViewData: DataStore<Preferences> by preferencesDataStore(name = "house_view")

class StoredHouseViewChoices(
    private val data: DataStore<Preferences>,
) : HouseViewChoices {
    override val choice: Flow<HouseViewChoice?> =
        data.data.map { stored ->
            val hub = stored[HUB] ?: return@map null
            // A name from a later version of the app is no choice at all.
            val view = HouseView.entries.find { it.name == stored[VIEW] } ?: return@map null
            HouseViewChoice(hub, view)
        }

    override suspend fun choose(choice: HouseViewChoice) {
        data.edit { stored ->
            stored[HUB] = choice.hub
            stored[VIEW] = choice.view.name
        }
    }

    private companion object {
        val HUB = stringPreferencesKey("hub")
        val VIEW = stringPreferencesKey("view")
    }
}

class MemoryHouseViewChoices(
    initial: HouseViewChoice? = null,
) : HouseViewChoices {
    private val held = MutableStateFlow(initial)

    override val choice: Flow<HouseViewChoice?> = held

    override suspend fun choose(choice: HouseViewChoice) {
        held.value = choice
    }
}

/** The view chosen on the hub at [address], and the list when none was. */
fun HouseViewChoice?.on(address: HubAddress): HouseView = this?.takeIf { it.hub == address.origin }?.view ?: HouseView.LIST
