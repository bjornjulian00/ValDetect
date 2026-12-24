package nl.valdetect

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w411dp-h891dp")
class ScreenTest {
  @get:Rule val screen = createAndroidComposeRule<MainActivity>()

  private fun find(text: String) = screen.onNodeWithText(text)

  @Test
  fun showsWhatWasFound() {
    val wifi = (screen.activity.application as App).sources[2]
    for (name in listOf("AP-Lobby", "AP-Floor-1")) {
      wifi.devices.hear("Office", Sighting(name, name, "Cisco", -50, mapOf("Security" to "WPA3-E", "WPS" to "On", "Channel" to "36")))
    }
    for (tab in listOf("NFC", "Bluetooth", "Cellular", "Radio", "Wi-Fi")) find(tab).performClick()
    find("2 APs").performClick()
    find("AP-Lobby").performClick()
    find("Best signal").assertIsDisplayed()
    find("Only new").performClick()
    find("AP-Lobby").assertDoesNotExist()
  }
}
