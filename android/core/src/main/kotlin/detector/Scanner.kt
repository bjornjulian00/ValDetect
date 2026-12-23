package detector

const val LAPS_TO_FORGET = 3

interface Detector {
  val group: String
  fun detect(capture: Capture): List<Sighting>
}

class Stop(val hz: Int, val rate: Int, val gain: Int, val seconds: Double, val detectors: List<Detector>)

// Takes the dongle round every stop, or only those of one group while locked to it.
class Scanner(private val dongle: Dongle, private val stops: List<Stop>, private val devices: Devices) {
  @Volatile var lockedTo = ""
  @Volatile var tunedTo = 0
  private var next = 0
  private val lapStarts = ArrayDeque<Long>()

  fun step() {
    val route = stops.filter { stop -> stop.detectors.any { it.group == lockedTo } }.ifEmpty { stops }
    if (next >= route.size) next = 0
    if (lockedTo != "") lapStarts.clear()
    if (lockedTo == "" && next == 0) startLap()
    listen(route[next])
    next = next + 1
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
