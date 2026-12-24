package nl.valdetect

import java.util.Locale
import kotlin.math.*

// Things in and around the building on the free bands at 433 and 868 MHz: meters, building controls and LoRa.

const val SURE_ENOUGH = 0.8  // How closely an opening has to match, out of 1. The check sum decides the rest

const val HEARD = 4.0        // Times louder than the quiet
const val HEARD_GAP = 4      // Blocks of quiet that end a burst

// Where a message opened the right way, to read on from.
private class Start(private val sound: FloatArray, private val place: Int, private val spacing: Double, private val opening: String,
  val hz: Int, val level: Int) {
  fun bits(count: Int) = bitsAfter(sound, place, spacing, opening, count)

  fun bytes(count: Int) = bits(8 * count)?.let { bytesOf(it) }

  // Bytes the way they go over a wire: a 0, the bits from the lowest up, and a 1.
  fun wiredBytes(count: Int): List<Int>? {
    val parts = bits(10 * count)?.toList()?.chunked(10) ?: return null
    return if (parts.any { it[0] == 1 || it[9] == 0 }) null else parts.map { part -> (1..8).sumOf { part[it] shl (it - 1) } }
  }
}

// A way of sending: where, how fast, how wide, and what every message opens with.
private class Way(private val hz: Int, private val bitRate: Double, private val width: Double, private val opening: String,
  private val isSwitching: Boolean = false) {
  fun messagesIn(capture: Capture, read: (Start) -> Sighting?): List<Sighting> {
    val found = capture.burstsAt(hz, width, HEARD, HEARD_GAP).flatMap { burst ->
      val wave = capture.cut(burst, width, 2 * width)
      val spacing = wave.rate / bitRate
      val sound = averaged(if (isSwitching) strengthOf(wave) else frequencyOf(wave), spacing.toInt())
      val length = (opening.length * spacing).toInt()
      messagesIn(sound.size - length, length) { start ->
        val isStart = abs(likeness(sound, start, spacing, opening)) > SURE_ENOUGH
        if (isStart) read(Start(sound, start, spacing, opening, hz, capture.level(burst.power))) else null
      }
    }
    return found.distinctBy { it.key }
  }
}

private val meter = Way(868_950_000, 100_000.0, 260_000.0, "0101010000111101")

val THREE_OF_SIX = listOf("010110", "001101", "001110", "001011", "011100", "011001", "011010", "010011", "101100", "100101",
  "100110", "100011", "110100", "110001", "110010", "101001").map { it.toInt(2) }

val METER_KINDS = mapOf(0x02 to "Electricity meter", 0x03 to "Gas meter", 0x04 to "Heat meter", 0x06 to "Hot water meter",
  0x07 to "Water meter", 0x08 to "Heat cost allocator", 0x0a to "Cooling meter", 0x0b to "Cooling meter", 0x0c to "Heat meter",
  0x0d to "Heating and cooling meter", 0x16 to "Cold water meter", 0x1a to "Smoke detector", 0x1b to "Room sensor",
  0x31 to "Gateway", 0x36 to "Repeater", 0x37 to "Repeater")

private fun isWhole(bytes: List<Int>, count: Int): Boolean {
  return remainder(bitsOf(bytes), 0, 8 * count, 0x3d65, 16, 0) xor 0xffff == bytes[count] * 256 + bytes[count + 1]
}

// Water, heat, gas and power meters (Wireless M-Bus, EN 13757, modes T and C). The reading is usually encrypted, but the maker,
// serial number and kind are not.
class Meters(override val group: String) : Detector {
  override fun detect(capture: Capture) = meter.messagesIn(capture) { start ->
    messageFrom(start)?.let { sightingFrom(it, start.level) }
  }

  // The header and as much of the rest as is needed, without the check sums.
  private fun messageFrom(start: Start): List<Int>? {
    val (first, second, length) = start.bytes(3) ?: return null
    if (first == 0x54 && second == 0x3d) {  // One check sum at the end instead of one after each part
      return if (length in 12..127) start.bytes(3 + length)?.drop(2)?.takeIf { isWhole(it, length - 1) } else null
    }
    fun read(count: Int) = if (first == 0x54 && second == 0xcd) start.bytes(2 + count)?.drop(2) else bytesFromSixes(start, count)
    val header = read(12)?.takeIf { isWhole(it, 10) } ?: return null
    val size = (header[0] - 9).coerceIn(1, 16)
    return header.take(10) + read(14 + size)?.drop(12)?.takeIf { isWhole(it, size) }.orEmpty()
  }

  // The older mode sends every four bits as six.
  private fun bytesFromSixes(start: Start, count: Int): List<Int>? {
    val bits = start.bits(12 * count) ?: return null
    val halves = List(2 * count) { THREE_OF_SIX.indexOf(numberFrom(bits, 6 * it, 6)) }
    return if (-1 in halves) null else halves.chunked(2) { (high, low) -> high * 16 + low }
  }

  private fun sightingFrom(message: List<Int>, level: Int): Sighting {
    val code = message[2] + 256 * message[3]
    val maker = listOf(code shr 10, code shr 5, code).map { 'A' - 1 + (it and 31) }.joinToString("")
    val serial = hex(message.subList(4, 8).reversed())
    return Sighting(maker + serial, METER_KINDS[message[9]] ?: "Meter", "$maker $serial", level, mapOf(
      "Maker" to maker,
      "Serial number" to serial,
      "Version" to message[8].toString(),
      "Encryption" to encryptionOf(message.drop(10))))
  }

  // Each way to wrap the reading starts with its own number, and says in another place how it is encrypted.
  private fun encryptionOf(reading: List<Int>): String? {
    fun modeAt(place: Int) = mapOf(0 to "None", 5 to "AES", 7 to "AES")[reading.getOrNull(place)?.and(31)]
    return when (reading.getOrNull(0)) {
      0x78 -> "None"
      0x7a -> modeAt(4)
      0x72 -> modeAt(12)
      0x8c -> encryptionOf(reading.drop(3))
      0x8d -> if (reading.getOrElse(6) { 0 } shr 5 == 1) "AES" else encryptionOf(reading.drop(9))
      0x90 -> "AES"  // Signs what comes after it, which is always encrypted
      else -> null   // The maker's own way
    }
  }
}

private const val Z_WAVE_START = "01010101010101010101010111110000"
private val zWave = Way(868_400_000, 40_000.0, 110_000.0, Z_WAVE_START)
private val fastZWave = Way(869_850_000, 100_000.0, 180_000.0, Z_WAVE_START)
private val enOcean = Way(868_300_000, 125_000.0, 280_000.0, "101010101001", isSwitching = true)
private val knx = Way(868_300_000, 32_768.0, 180_000.0, "111000100101101001")
private val evohome = Way(868_300_000, 38_400.0, 160_000.0, "010101010101111111110000000001")
private val ioHome = listOf(868_250_000, 868_950_000, 869_850_000).map { Way(it, 38_400.0, 100_000.0, "010101111111110110011001") }

private val ENOCEAN_KINDS = mapOf(0xf6 to "switch", 0xd5 to "contact", 0xa5 to "sensor", 0xd2 to "controller")
private val ENOCEAN_BUTTONS = listOf("A on", "A off", "B on", "B off")
private val EVOHOME_KINDS = mapOf(1 to "controller", 2 to "floor heating", 3 to "thermostat", 4 to "radiator valve",
  7 to "hot water sensor", 10 to "boiler bridge", 12 to "thermostat", 13 to "relay", 18 to "gateway", 22 to "thermostat", 30 to "gateway",
  32 to "ventilation", 34 to "thermostat")

// Locks, light switches, blinds and heating. Every maker has a way of its own, but nearly all say in the open who is talking.
class BuildingControls(override val group: String) : Detector {
  override fun detect(capture: Capture): List<Sighting> {
    return zWave.messagesIn(capture) { zWaveFrom(it, 1) } + fastZWave.messagesIn(capture) { zWaveFrom(it, 2) } +
      enOcean.messagesIn(capture, ::enOceanFrom) + knx.messagesIn(capture, ::knxFrom) + evohome.messagesIn(capture, ::evohomeFrom) +
      ioHome.flatMap { it.messagesIn(capture, ::ioHomeFrom) }
  }

  // Locks, sockets and sensors (ITU-T G.9959, rates R2 and R3). The fast rate has one byte more in its header and its check sum.
  private fun zWaveFrom(start: Start, checkBytes: Int): Sighting? {
    val length = start.bytes(8)?.last()?.takeIf { it in 8 + 2 * checkBytes..170 } ?: return null
    val message = start.bytes(length) ?: return null
    val left = if (checkBytes == 1) message.fold(0xff, Int::xor) else remainder(bitsOf(message), 0, 8 * length, 0x1021, 16, 0x1d0f)
    if (left != 0) return null
    val home = hex(message.take(4))
    val (to, command) = message.drop(7 + checkBytes)
    val hasCommand = message[5] % 16 == 1 && length > 8 + 2 * checkBytes
    val encryption = mapOf(0x98 to "S0", 0x9f to "S2")[command] ?: "None"
    return Sighting(home + message[4], "Z-Wave node ${message[4]}", "Home $home", start.level, mapOf(
      "Recipient" to if (to == 0xff) "Broadcast" else "Node $to",
      "Encryption" to if (hasCommand) encryption else null,
      "Frequency" to megahertz(start.hz)))
  }

  // Switches and sensors that live off light or the push of a finger (ISO/IEC 14543-3-10).
  private fun enOceanFrom(start: Start): Sighting? {
    val bytes = (8..24).firstNotNullOfOrNull { count -> start.bits(12 * count)?.let { enOceanBytesOf(it) } } ?: return null
    val status = bytes[bytes.size - 2]
    val isWhole = if (status < 0x80) isSum(bytes) else remainder(bitsOf(bytes), 0, 8 * bytes.size, 0x07, 8, 0) == 0
    if (!isWhole) return null
    val (kind, data) = bytes
    val number = hex(bytes.takeLast(6).take(4))
    return Sighting(number, "EnOcean ${ENOCEAN_KINDS[kind] ?: "device"}", "Number $number", start.level, mapOf(
      "Button" to if (kind == 0xf6 && status == 0x30) ENOCEAN_BUTTONS.getOrNull(data shr 5) else null,
      "State" to if (kind != 0xd5) null else if (data % 2 == 1) "Closed" else "Open",
      "Encryption" to if (kind in 0x30..0x35) "AES" else "None"))
  }

  // After the sixth and the third lowest bit of every byte comes its opposite, and at the end 01 as long as another byte follows.
  private fun enOceanBytesOf(bits: IntArray): List<Int>? {
    val parts = bits.toList().chunked(12)
    val isRight = parts.all { it[2] != it[3] && it[6] != it[7] && it[10] != it[11] } && parts.indexOfFirst { it[10] == 1 } == parts.size - 1
    return if (isRight) bytesOf(parts.flatMap { it.slice(listOf(0, 1, 2, 4, 5, 6, 8, 9)) }.toIntArray()) else null
  }

  // The standard of larger buildings. It is sent like a meter: the first block says who it is from, the second one what for.
  private fun knxFrom(start: Start): Sighting? {
    fun bytes(count: Int) = start.bits(16 * count)?.let { Halves.MANCHESTER.bitsFrom(it, 0) }?.let { bytesOf(it) }
    val first = bytes(12)?.takeIf { it[0] in 17..80 && it[1] == 0x44 && it[2] == 0xff && isWhole(it, 10) } ?: return null
    val length = minOf(16, first[0] - 9)
    val second = bytes(14 + length)?.drop(12)?.takeIf { isWhole(it, length) } ?: return null
    fun address(at: Int) = "${second[at] shr 4}.${second[at] % 16}.${second[at + 1]}"
    val isToGroup = second[5] >= 0x80
    val number = hex(first.subList(4, 10))
    return Sighting(number + address(1), "KNX device", "Address ${address(1)}", start.level, mapOf(
      "Recipient" to if (isToGroup) "Group ${second[3] shr 3}/${second[3] % 8}/${second[4]}" else "Address ${address(3)}",
      (if (second[5] % 2 == 1) "Domain" else "Serial number") to number,
      "Battery" to if (first[3] and 2 == 0) "Low" else "Good",
      "Encryption" to if ((second[6] and 3) * 256 + second[7] == 0x3f1) "Data Secure" else "None"))
  }

  // Heating by Honeywell Home, and ventilation of a few makers.
  private fun evohomeFrom(start: Start): Sighting? {
    val wired = (22..128 step 2).firstNotNullOfOrNull { count -> start.wiredBytes(count)?.takeIf { it.last() == 0x35 } } ?: return null
    val bytes = Halves.MANCHESTER.bitsFrom(bitsOf(wired.drop(3).dropLast(1)), 0)?.let { bytesOf(flipped(it)) } ?: return null
    if (bytes.sum() % 256 != 0) return null
    val kind = bytes[1] shr 2
    val number = "%02d:%06d".format(kind, (bytes[1] % 4) * 65_536 + bytes[2] * 256 + bytes[3])
    val rest = bytes.drop(1 + 3 * listOf(3, 1, 2, 2)[bytes[0] / 4 % 4] + Integer.bitCount(bytes[0] % 4)).dropLast(1)
    if (rest.size < 4) return null
    val command = rest[0] * 256 + rest[1]
    val rooms = rest.drop(3).chunked(3).filter { it.size == 3 }.map { signed(it[1] * 256 + it[2], 16) / 100.0 }
    val degrees = rooms.filter { it in -50.0..100.0 }.joinToString { "%.1f °C".format(Locale.ROOT, it) }
    return Sighting(number, "Evohome ${EVOHOME_KINDS[kind] ?: "device"}", number, start.level, mapOf(
      "Temperature" to if (command == 0x30c9) degrees else null,
      "Set to" to if (command == 0x2309) degrees else null,
      "Window" to if (command != 0x12b0 || rest.size < 5) null else if (rest[4] == 0) "Closed" else "Open",
      "Encryption" to "None"))
  }

  // Blinds, windows and awnings by Somfy, Velux and others.
  private fun ioHomeFrom(start: Start): Sighting? {
    val first = start.wiredBytes(1)?.single() ?: return null
    val bytes = start.wiredBytes(3 + first % 32)?.takeIf { it.size > 10 } ?: return null
    if (remainder(bitsOf(bytes.map { Integer.reverse(it) ushr 24 }), 0, 8 * bytes.size, 0x1021, 16, 0) != 0) return null
    val isOneWay = first and 0x20 != 0
    val position = if (isOneWay && bytes[8] == 0 && bytes.size > 14) bytes[11] * 256 + bytes[12] else null
    val number = hex(bytes.subList(5, 8))
    return Sighting(number, if (isOneWay) "io-homecontrol remote" else "io-homecontrol device", "Number $number", start.level, mapOf(
      "Recipient" to hex(bytes.subList(2, 5)),
      "Command" to if (position == 0xd200) "Stop" else position?.takeIf { it <= 0xc800 }?.let { "Move to ${it / 512}%" },
      "Encryption" to if (isOneWay) "None, but signed" else null,
      "Made by" to "Somfy, Velux and others",
      "Frequency" to megahertz(start.hz)))
  }
}

const val LORA_REPEATS = 5        // Sweeps in a row that have to match
const val LORA_STANDS_OUT = 12.0  // Times stronger than the average tone

val LORA_NETWORKS = mapOf(0x12 to "Private LoRa", 0x2b to "Meshtastic", 0x34 to "LoRaWAN")

class LoraChannel(val hz: Int, val width: Int)

class LoraStart(val channel: LoraChannel, val factor: Int, val sync: Int, val purity: Double, val power: Double)

// LoRa sends slow sweeps up through its channel. Multiplying by the opposite sweep turns each into a steady tone, which
// stands out even when the signal is well below the noise.
class Lora(override val group: String, private val channels: List<LoraChannel>) : Detector {
  override fun detect(capture: Capture): List<Sighting> {
    return channels.filter { capture.covers(it.hz) }.groupBy { it.hz }.values.mapNotNull { sightingOn(it, capture) }
  }

  // A sweep twice as wide and four times as long climbs just as fast, so one signal can match both. The narrow one then
  // still sees a clean part of it, while the wide one sees at most a quarter of a narrow signal.
  private fun sightingOn(widths: List<LoraChannel>, capture: Capture): Sighting? {
    val best = widths.flatMap { startsOn(it, capture) }.maxByOrNull { it.purity * it.channel.width } ?: return null
    val hz = best.channel.hz
    return Sighting("$hz ${best.factor} ${best.sync}", LORA_NETWORKS[best.sync] ?: "LoRa", megahertz(hz), capture.level(best.power), mapOf(
      "Spreading factor" to "SF${best.factor}",
      "Bandwidth" to "${best.channel.width / 1000} kHz",
      "Sync word" to "0x%02X".format(best.sync)))
  }

  private fun startsOn(channel: LoraChannel, capture: Capture): List<LoraStart> {
    val wave = capture.channel(channel.hz, channel.width.toDouble(), (capture.wave.rate / channel.width).toInt())
    return (7..12).mapNotNull { Sweeps(channel, wave, it).findStart() }
  }
}

fun sweepAngle(n: Int, size: Int) = PI * (n.toDouble() * n / size - n) % (2 * PI)

// Looks through a channel for sweeps of one length.
class Sweeps(private val channel: LoraChannel, private val wave: Wave, private val factor: Int) {
  private val size = 1 shl factor
  private val fourier = Fourier(size)
  private val downI = FloatArray(size) { cos(sweepAngle(it, size)).toFloat() }
  private val downQ = FloatArray(size) { -sin(sweepAngle(it, size)).toFloat() }
  private val i = FloatArray(size)
  private val q = FloatArray(size)

  private class Tone(val bin: Int, val power: Float, val standsOut: Double)

  fun findStart(): LoraStart? {
    var repeats = 0
    var before = -10
    for (block in 0 until wave.size / size) {
      val tone = toneAt(block * size)
      repeats = if (isNear(tone.bin, before) && tone.standsOut > LORA_STANDS_OUT) repeats + 1 else 0
      before = tone.bin
      if (repeats == LORA_REPEATS - 1) return readSync((block + 1) * size - tone.bin, tone)
    }
    return null
  }

  // The opening sweeps are followed by two more that start part way up, by eight steps for each unit of the sync word.
  private fun readSync(aligned: Int, opening: Tone): LoraStart? {
    for (start in aligned..wave.size - 2 * size step size) {
      val first = toneAt(start).bin
      if (isNear(first, 0)) continue
      val sync = nibble(first) * 16 + nibble(toneAt(start + size).bin)
      return LoraStart(channel, factor, sync, opening.standsOut / size, opening.power.toDouble() / size / size)
    }
    return null
  }

  private fun nibble(bin: Int) = (bin + 4) / 8 and 15

  private fun isNear(bin: Int, other: Int) = abs(bin - other).let { it <= 1 || it == size - 1 }

  private fun toneAt(start: Int): Tone {
    for (n in 0 until size) {
      i[n] = wave.i[start + n] * downI[n] - wave.q[start + n] * downQ[n]
      q[n] = wave.i[start + n] * downQ[n] + wave.q[start + n] * downI[n]
    }
    fourier.forward(i, q)
    var best = 0
    var most = 0f
    var total = 0.0
    for (n in 0 until size) {
      val power = i[n] * i[n] + q[n] * q[n]
      total = total + power
      if (power <= most) continue
      most = power
      best = n
    }
    return Tone(best, most, most * size / (total + 1e-12))
  }
}
