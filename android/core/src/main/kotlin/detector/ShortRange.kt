package detector

import kotlin.math.*

// Things in and around the house on the free bands at 433 and 868 MHz: meters, smart homes and LoRa.

const val SURE_ENOUGH = 0.8  // How closely an opening has to match, out of 1. The check sum decides the rest

// A channel where every message opens with the same bits.
private class Messages(private val capture: Capture, hz: Int, width: Double, shrink: Int, bitRate: Double, private val opening: String) {
  private val wave = capture.channel(hz, width, shrink)
  private val spacing = wave.rate / bitRate
  private val sound = averaged(frequencyOf(wave), spacing.toInt())

  fun find(read: (Int) -> Sighting?): List<Sighting> {
    val length = (opening.length * spacing).toInt()
    return messagesIn(sound.size - length, length) { if (abs(likeness(sound, it, spacing, opening)) > SURE_ENOUGH) read(it) else null }
  }

  fun bitsAt(start: Int, count: Int) = bitsAfter(sound, start, spacing, opening, count)

  fun bytesAt(start: Int, count: Int) = bitsAt(start, 8 * count)?.let { bytesOf(it) }

  fun levelAt(start: Int) = capture.level(loudestPower(wave.part(start, start + 100)))
}

const val METER_HZ = 868_950_000
const val METER_START = "0101010000111101"

val THREE_OF_SIX = listOf("010110", "001101", "001110", "001011", "011100", "011001", "011010", "010011", "101100", "100101",
  "100110", "100011", "110100", "110001", "110010", "101001").map { it.toInt(2) }

val METER_KINDS = mapOf(0x02 to "Electricity meter", 0x03 to "Gas meter", 0x04 to "Heat meter", 0x06 to "Hot water meter",
  0x07 to "Water meter", 0x08 to "Heat cost allocator", 0x0a to "Cooling meter", 0x0b to "Cooling meter", 0x0c to "Heat meter",
  0x0d to "Heating and cooling meter", 0x16 to "Cold water meter", 0x1a to "Smoke detector", 0x1b to "Room sensor",
  0x31 to "Gateway", 0x36 to "Repeater", 0x37 to "Repeater")

// Water, heat, gas and power meters (Wireless M-Bus, EN 13757-4, modes T and C). The reading is usually encrypted, but the
// maker, serial number and kind are not.
class Meters(override val group: String) : Detector {
  override fun detect(capture: Capture): List<Sighting> {
    val messages = Messages(capture, METER_HZ, 260_000.0, (capture.wave.rate / 500_000).toInt(), 100_000.0, METER_START)
    return messages.find { start -> headerAt(start, messages)?.let { sightingFrom(it, messages.levelAt(start)) } }.distinctBy { it.key }
  }

  private fun headerAt(start: Int, messages: Messages): List<Int>? {
    val (first, second, length) = messages.bytesAt(start, 3) ?: return null
    if (first == 0x54 && second == 0xcd) return messages.bytesAt(start, 14)?.drop(2)?.takeIf { isWhole(it, 10) }
    if (first == 0x54 && second == 0x3d) {  // One check sum at the end instead of one after the header
      return if (length in 12..127) messages.bytesAt(start, 3 + length)?.drop(2)?.takeIf { isWhole(it, length - 1) } else null
    }
    val bits = messages.bitsAt(start, 144) ?: return null  // The older mode sends every four bits as six
    val halves = List(24) { THREE_OF_SIX.indexOf(numberFrom(bits, 6 * it, 6)) }
    if (-1 in halves) return null
    return halves.chunked(2) { (high, low) -> high * 16 + low }.takeIf { isWhole(it, 10) }
  }

  private fun isWhole(bytes: List<Int>, count: Int): Boolean {
    return remainder(bitsOf(bytes), 0, 8 * count, 0x3d65, 16, 0) xor 0xffff == bytes[count] * 256 + bytes[count + 1]
  }

  private fun sightingFrom(header: List<Int>, level: Int): Sighting {
    val code = header[2] + 256 * header[3]
    val maker = listOf(code shr 10, code shr 5, code).map { 'A' - 1 + (it and 31) }.joinToString("")
    val serial = hex(header.subList(4, 8).reversed())
    return Sighting(maker + serial, METER_KINDS[header[9]] ?: "Meter", "$maker $serial", level,
      mapOf("Maker" to maker, "Serial number" to serial, "Version" to header[8].toString()))
  }
}

const val HOME_START = "01010101010101010101010111110000"

class HomeRate(val hz: Int, val bits: Double, val width: Double, val hasLongCheck: Boolean)

val HOME_RATES = listOf(HomeRate(868_400_000, 40_000.0, 110_000.0, false), HomeRate(869_850_000, 100_000.0, 180_000.0, true))

// Z-Wave locks, sockets and sensors (ITU-T G.9959, rates R2 and R3). Every message names its home and its sender.
class SmartHome(override val group: String) : Detector {
  override fun detect(capture: Capture) = HOME_RATES.flatMap { sightingsAt(it, capture) }.distinctBy { it.key }

  private fun sightingsAt(rate: HomeRate, capture: Capture): List<Sighting> {
    val messages = Messages(capture, rate.hz, rate.width, 5, rate.bits, HOME_START)
    return messages.find { start -> messageAt(start, messages, rate)?.let { sightingFrom(it, rate, messages.levelAt(start)) } }
  }

  private fun messageAt(start: Int, messages: Messages, rate: HomeRate): List<Int>? {
    val length = messages.bytesAt(start, 8)?.last()
    if (length == null || length !in 10..170) return null
    val message = messages.bytesAt(start, length) ?: return null
    val left = if (rate.hasLongCheck) remainder(bitsOf(message), 0, 8 * length, 0x1021, 16, 0x1d0f) else message.fold(0xff, Int::xor)
    return message.takeIf { left == 0 }
  }

  private fun sightingFrom(message: List<Int>, rate: HomeRate, level: Int): Sighting {
    val home = hex(message.take(4))
    val to = message[if (rate.hasLongCheck) 9 else 8]
    return Sighting(home + message[4], "Z-Wave node ${message[4]}", "Home $home", level,
      mapOf("Recipient" to if (to == 0xff) "Broadcast" else "Node $to", "Frequency" to megahertz(rate.hz)))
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
