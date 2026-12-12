package io.github.dgproman.pihome.house

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import io.github.dgproman.pihome.session.HOME
import io.github.dgproman.pihome.session.address
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class HouseViewChoicesTest {
    @get:Rule val folder = TemporaryFolder()

    private val data by lazy { PreferenceDataStoreFactory.create { File(folder.root, "house_view.preferences_pb") } }
    private val choices by lazy { StoredHouseViewChoices(data) }

    @Test
    fun `nothing chosen is the list`() =
        runTest {
            assertNull(choices.choice.first())
            assertEquals(HouseView.LIST, choices.choice.first().on(HOME.address))
        }

    @Test
    fun `a choice reads back as it was made, on the hub it was made on`() =
        runTest {
            choices.choose(HouseViewChoice(HOME.address.origin, HouseView.PLAN))

            assertEquals(HouseViewChoice(HOME.address.origin, HouseView.PLAN), choices.choice.first())
            assertEquals(HouseView.PLAN, choices.choice.first().on(HOME.address))
        }

    @Test
    fun `a choice made on one hub is the list on another`() =
        runTest {
            choices.choose(HouseViewChoice(HOME.address.origin, HouseView.PLAN))

            assertEquals(HouseView.LIST, choices.choice.first().on(address("http://192.168.1.21:5002")))
        }

    @Test
    fun `a view this version does not know is no choice`() =
        runTest {
            data.edit {
                it[stringPreferencesKey("hub")] = HOME.address.origin
                it[stringPreferencesKey("view")] = "MAP"
            }

            assertNull(choices.choice.first())
            assertEquals(HouseView.LIST, choices.choice.first().on(HOME.address))
        }
}
