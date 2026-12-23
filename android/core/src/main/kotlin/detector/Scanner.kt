package detector

const val LAPS_TO_FORGET = 3

interface Detector {
  val group: String
  fun detect(capture: Capture): List<Sighting>
}

class Stop(val hz: Int, val rate: Int, val gain: Int, val seconds: Double, val detectors: List<Detector>)

// Takes the dongle round every stop, or only those of one group while locked to it.
class Scanner(private val dongle: Dongle, private val stops: List<Stop>, private val devices: Devices, private val speaker: (ShortArray) -> Unit) {
  @Volatile var lockedTo = ""
  @Volatile var tunedTo = 0
  @Volatile var station: Station? = null  // Set to stay on one signal and hear it
  private var player: Player? = null
  private var next = 0
  private val lapStarts = ArrayDeque<Long>()

  fun step() {
    val wanted = station
    if (wanted != null) return play(wanted)
    player = null
    val route = stops.filter { stop -> stop.detectors.any { it.group == lockedTo } }.ifEmpty { stops }
    if (next >= route.size) next = 0
    if (lockedTo != "") lapStarts.clear()
    if (lockedTo == "" && next == 0) startLap()
    listen(route[next])
    next = next + 1
  }

  private fun play(wanted: Station) {
    if (player?.station != wanted) {
      tunedTo = wanted.hz
      player = Player(wanted)
      if (!dongle.tune(wanted.hz, PLAY_RATE, PLAY_GAIN)) return
    }
    speaker(player!!.soundOf(dongle.read(wanted.hz, PLAY_SECONDS)))
  }

  private fun startLap() {
    lapStarts.addLast(clock())
    if (lapStarts.size <= LAPS_TO_FORGET) return
    devices.forgetBefore(lapStarts.removeFirst())
  }

  private fun listen(stop: Stop) {
    tunedTo = stop.hz
    if (!dongle.tune(stop.hz, stop.rate, stop.gain)) return
    val capture = dongle.read(stop.hz, stop.seconds)
    for (detector in stop.detectors) {
      if (lockedTo != "" && detector.group != lockedTo) continue
      for (sighting in detector.detect(capture)) devices.hear(detector.group, sighting)
    }
  }
}
