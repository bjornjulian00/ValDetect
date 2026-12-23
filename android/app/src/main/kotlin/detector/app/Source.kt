package detector.app

import detector.Devices
import detector.Station

// A radio to list devices from. Each one is a tab.
interface Source {
  val name: String
  val groups: List<String>  // Always shown, in this order, even while empty
  val permissions: List<String> get() = emptyList()  // Asked for once, when the app opens
  val devices: Devices
  val status: String        // One line on what it is doing, or what it needs from you
  var lockedTo: String      // The group to concentrate on, or empty for all of them

  fun listenTo(station: Station?) {}  // Null to go back to looking around

  fun start()
  fun stop()
}
