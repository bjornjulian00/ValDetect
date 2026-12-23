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

  // What to play out loud instead of looking around. Most radios have nothing to play.
  var playing: Station?
    get() = null
    set(_) {}

  fun start()
  fun stop()
}
