package detector

const val LOUD_ENOUGH = 10  // dB above empty air

class Channel(val hz: Int, val name: String)

fun channelsFrom(first: Int, last: Int, step: Int, name: (Int) -> String): List<Channel> {
  return (first..last step step).map { Channel(it, name(it)) }
}

fun megahertz(hz: Int): String {
  return "%.4f".format(java.util.Locale.ROOT, hz / 1e6).dropLastWhile { it == '0' }.removeSuffix(".") + " MHz"
}

// A loud signal spills into the channels beside it, so only the loudest of any three neighbours counts.
fun activeChannels(spectrum: Spectrum, capture: Capture, channels: List<Channel>, width: Double): List<Channel> {
  val edge = capture.wave.rate * 0.45
  val inRange = channels.filter { kotlin.math.abs(capture.offsetOf(it.hz)) < edge }
  val powers = inRange.map { spectrum.powerAt(capture.offsetOf(it.hz), width) }
  val active = ArrayList<Channel>()
  for (n in inRange.indices) {
    if (n > 0 && powers[n - 1] > powers[n]) continue
    if (n < powers.size - 1 && powers[n + 1] > powers[n]) continue
    if (spectrum.aboveFloor(capture.offsetOf(inRange[n].hz), width) < LOUD_ENOUGH) continue
    active.add(inRange[n])
  }
  return active
}
