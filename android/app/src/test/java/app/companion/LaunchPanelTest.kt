package app.companion

import app.companion.launch.ItemState
import app.companion.ui.launchIcon
import app.companion.ui.launchStatus
import app.companion.ui.LaunchEnd
import app.companion.ui.launchEnd
import org.junit.Assert.*
import org.junit.Test

class LaunchPanelTest {
    @Test fun unknownIconKeysFallBackToApp() {
        assertEquals(launchIcon("app"), launchIcon("../../etc/passwd"))
        assertNotEquals(launchIcon("app"), launchIcon("spotify"))
    }
    @Test fun statusLines() {
        assertEquals(R.string.launch_starting, launchStatus(ItemState.Launching))
        assertEquals(R.string.launch_failed, launchStatus(ItemState.Failed))
        assertNull(launchStatus(null))
    }
    @Test fun oneEditTileOutsideEditMode() {
        assertEquals(listOf(LaunchEnd.Edit), launchEnd(editing = false, connected = true)) // no add or remove outside edit mode
        assertEquals(listOf(LaunchEnd.Add, LaunchEnd.Done), launchEnd(editing = true, connected = true))
        assertTrue(launchEnd(editing = true, connected = false).isEmpty())
    }
}
