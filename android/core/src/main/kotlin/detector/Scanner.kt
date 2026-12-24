package detector

import java.io.File
import java.util.Locale
import java.util.concurrent.CompletableFuture

const val LAPS_TO_FORGET = 3
const val LOUD_ENOUGH = 10  // dB above empty air
const val SHORT_RANGE_RATE = 2_000_000
const val FOLLOW_SECONDS = 0.25  // At least, so that the graph of a device you walk towards shows the last ten seconds

interface Detector {
  val group: String
  fun detect(capture: Capture): List<Sighting>
}

// A place to listen, for how long and what for. Gains are in tenths of a dB.
class Stop(val hz: Int, val rate: Int, val gain: Int, val seconds: Double, val detectors: List<Detector>)

class Channel(val hz: Int, val name: String)

fun megahertz(hz: Int) = "%.4f".format(Locale.ROOT, hz / 1e6).trimEnd('0').removeSuffix(".") + " MHz"

fun channelsFrom(first: Int, last: Int, step: Int, name: (Int) -> String = ::megahertz): List<Channel> {
  return (first..last step step).map { Channel(it, name(it)) }
}

// Channels 1 to 28 and 60 to 88. Some have a second frequency for the shore, 4.6 MHz up.
private fun marineChannels(): List<Channel> {
  fun number(hz: Int) = (hz - 156_050_000) / 50_000 + if (hz % 50_000 == 0) 1 else 61
  return channelsFrom(156_050_000, 157_425_000, 25_000) { "Channel ${number(it)}" } +
    channelsFrom(160_650_000, 161_950_000, 25_000) { "Channel ${number(it - 4_600_000)} shore" }
}

private val airband = Airband("Airband", airbandChannels())
private val aircraft = Aircraft("Aircraft")
private val ships = Ships("Ships")
private val marine = TwoWay("Marine radio", marineChannels())
private val tetra = Tetra("TETRA", channelsFrom(390_012_500, 394_987_500, 25_000) + channelsFrom(420_012_500, 429_987_500, 25_000))
private val pmr = TwoWay("PMR446", channelsFrom(446_006_250, 446_193_750, 12_500) { "Channel ${(it - 446_006_250) / 12_500 + 1}" })
private val businessChannels = channelsFrom(450_000_000, 470_000_000, 12_500)
private val business = TwoWay("Business radio", businessChannels)
private val pagers = Pagers("Pagers", (channelsFrom(169_425_000, 169_800_000, 25_000) + businessChannels +
  listOf(448_425_000, 466_206_250).map { Channel(it, megahertz(it)) }).sortedBy { it.hz })
private val microphones = Microphones("Wireless microphones")
private val lora = Lora("LoRa", listOf(433_175_000, 433_375_000, 433_575_000, 868_100_000, 868_300_000, 868_500_000, 869_525_000)
  .map { LoraChannel(it, 125_000) } + LoraChannel(869_525_000, 250_000))
private val meters = Meters("Smart meters")
private val controls = BuildingControls("Building controls")
private val remotes = Remotes("Remotes and sensors", listOf(433_070_000..434_790_000, 868_000_000..869_800_000),
  leaveOut = listOf(868_380_000..868_440_000, 868_850_000..869_050_000))
private val jammers = Jammers("Jammers")
private val broadcast = Broadcast("FM radio", channelsFrom(87_500_000, 108_000_000, 100_000))
private val masts5G = Cells("5G", Nr)
private val masts4G = Cells("4G", Lte)
private val masts3G = Cells("3G", Umts)
private val masts2G = Masts2G("2G", gsmChannels())

// What one tab goes round for with the dongle: its groups, from top to bottom, and where to listen.
class Round(detectors: List<Detector>, val stops: List<Stop>) {
  val groups = detectors.map { it.group }
}

val RADIO = Round(
  listOf(aircraft, airband, ships, marine, tetra, pmr, business, pagers, microphones, lora, meters, controls, remotes, jammers, broadcast),
  listOf(
    Stop(1_090_000_000, ADSB_RATE, 496, 1.0, listOf(aircraft)),
    Stop(QUIET_HZ, SHORT_RANGE_RATE, 328, 0.05, listOf(jammers)),
    Stop(GPS_HZ, SHORT_RANGE_RATE, 328, 0.1, listOf(jammers)),
    Stop(156_750_000, TWO_WAY_RATE, 402, 0.5, listOf(marine)),
    Stop(161_300_000, TWO_WAY_RATE, 402, 2.0, listOf(marine, ships)),
    Stop(169_600_000, TWO_WAY_RATE, 402, 2.0, listOf(pagers)),
    Stop(446_100_000, TWO_WAY_RATE, 402, 1.0, listOf(pmr)),
    Stop(433_920_000, SHORT_RANGE_RATE, 328, 2.0, listOf(remotes, lora, jammers)),
    Stop(868_950_000, SHORT_RANGE_RATE, 328, 3.0, listOf(meters, controls, lora, remotes, jammers))) +
  sweep(391_000_000, 394_500_000, TETRA_RATE, 402, 1.1, tetra) +
  sweep(421_000_000, 429_000_000, TETRA_RATE, 402, 1.1, tetra) +
  sweep(449_000_000, 469_000_000, TWO_WAY_RATE, 402, 0.5, business, pagers) +
  sweep(119_000_000, 136_000_000, TWO_WAY_RATE, 402, 0.25, airband) +
  sweep(471_000_000, 693_000_000, TWO_WAY_RATE, 297, 0.04, microphones) +
  sweep(824_000_000, 831_000_000, TWO_WAY_RATE, 297, 0.04, microphones) + Stop(864_000_000, TWO_WAY_RATE, 297, 0.04, listOf(microphones)) +
  sweep(88_500_000, 107_000_000, FM_RATE, 166, 1.0, broadcast))

val CELLULAR = Round(
  listOf(masts5G, masts4G, masts3G, masts2G),
  sweep(758_500_000, 787_300_000, CELL_RATE, 297, 0.042, masts4G, masts5G, step = 1_200_000) +
  sweep(792_100_000, 819_700_000, CELL_RATE, 297, 0.042, masts4G, masts5G, step = 1_200_000) +
  sweep(925_300_000, 958_900_000, CELL_RATE, 297, 0.042, masts3G, masts4G, masts5G, step = 1_200_000) +
  sweep(922_000_000, 959_000_000, GSM_RATE, 297, 0.12, masts2G))

private fun sweep(first: Int, last: Int, rate: Int, gain: Int, seconds: Double, vararg detectors: Detector,
  step: Int = 2_000_000): List<Stop> {
  return (first until last + step step step).map { Stop(minOf(it, last), rate, gain, seconds, detectors.toList()) }
}

// Looks at every busy channel of a band.
abstract class ChannelDetector(override val group: String, private val channels: List<Channel>, private val width: Double,
  private val bins: Int) : Detector {
  protected abstract fun sightingOn(channel: Channel, capture: Capture): Sighting?

  override fun detect(capture: Capture): List<Sighting> {
    val spectrum = spectrumOf(capture.wave, bins)
    val inRange = channels.filter { capture.covers(it.hz) }
    val powers = inRange.map { spectrum.powerAt(capture.offsetOf(it.hz), width) }
    val busy = inRange.filterIndexed { n, channel ->
      // A loud signal spills into the channels beside it, so only the loudest of any three neighbours counts
      val isLoudest = powers.subList(maxOf(0, n - 1), minOf(powers.size, n + 2)).none { it > powers[n] }
      isLoudest && spectrum.aboveFloor(capture.offsetOf(channel.hz), width) >= LOUD_ENOUGH
    }
    return busy.mapNotNull { sightingOn(it, capture) }
  }
}

// Takes the dongle round every stop, only those of one group while locked to it, or just one while following a device in it.
// What was heard at a stop is looked into while the dongle already listens at the next.
class Scanner(private val dongle: Dongle, private val stops: List<Stop>, private val devices: Devices,
  private val onTune: (Int) -> Unit, private val onSound: (ShortArray) -> Unit) {
  var lockedTo = ""
  var following = ""
  var station: Station? = null  // Set to stay on one signal and hear it
  private var player: Player? = null
  private var next = 0
  private val lapStarts = ArrayDeque<Long>()
  private var looking = CompletableFuture.completedFuture<Void>(null)

  fun step() {
    station?.let { return play(it) }
    player = null
    devices.all().find { it.id == following && it.group == lockedTo }?.stop?.let { return listen(it, maxOf(it.seconds, FOLLOW_SECONDS)) }
    val route = stops.filter { stop -> stop.detectors.any { it.group == lockedTo } }.ifEmpty { stops }
    if (next >= route.size) next = 0
    if (lockedTo != "") lapStarts.clear()
    if (lockedTo == "" && next == 0) startLap()
    listen(route[next])
    next = next + 1
  }

  private fun play(wanted: Station) {
    if (player?.station != wanted) {
      onTune(wanted.hz)
      if (!dongle.tune(wanted.hz, PLAY_RATE, PLAY_GAIN)) return
      player = Player(wanted)
    }
    player?.let { onSound(it.soundOf(dongle.read(wanted.hz, PLAY_SECONDS))) }
  }

  private fun startLap() {
    lapStarts.addLast(clock())
    if (lapStarts.size > LAPS_TO_FORGET) devices.forgetBefore(lapStarts.removeFirst())
  }

  private fun listen(stop: Stop, seconds: Double = stop.seconds) {
    onTune(stop.hz)
    if (!dongle.tune(stop.hz, stop.rate, stop.gain)) return
    val capture = dongle.read(stop.hz, seconds)
    val wanted = stop.detectors.filter { lockedTo == "" || it.group == lockedTo }
    finish()  // One at a time, so that they never pile up
    looking = CompletableFuture.runAsync { for (detector in wanted) look(detector, capture, stop) }
  }

  // One detector that trips over a strange signal does not take the rest down with it.
  private fun look(detector: Detector, capture: Capture, stop: Stop) {
    val found = runCatching { detector.detect(capture) }.getOrDefault(emptyList())
    for (sighting in found) devices.hear(detector.group, sighting, "${detector.group}/${sighting.key}", stop)
  }

  fun finish() {
    looking.join()
  }
}

// Runs every detector on a recording from rtl_sdr or rtl_433:
//   ./gradlew :core:run --args="recording.cu8 868900000 1600000"
fun main(args: Array<String>) {
  val capture = captureFrom(File(args[0]).readBytes(), args[1].toInt(), args[2].toInt(), 0)
  for (detector in (RADIO.stops + CELLULAR.stops).flatMap { it.detectors }.distinct()) {
    for (found in detector.detect(capture)) println("${detector.group}: ${found.name}, ${found.where}, ${found.level} dB, ${found.facts}")
  }
}
