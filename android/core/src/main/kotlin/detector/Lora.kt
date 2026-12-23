package detector

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

// LoRa sends slow sweeps up through its channel. Multiplying by the opposite sweep turns each into a steady tone, which
// stands out even when the signal is well below the noise.

const val LORA_REPEATS = 5        // Sweeps in a row that have to match
const val LORA_STANDS_OUT = 12.0  // Times stronger than the average tone

class LoraChannel(val hz: Int, val width: Int)

class Lora(override val group: String, private val channels: List<LoraChannel>) : Detector {
  override fun detect(capture: Capture): List<Sighting> {
    val found = LinkedHashMap<String, Sighting>()
    for (channel in channels) {
      val wave = channel(capture.wave, capture.offsetOf(channel.hz), channel.width.toDouble(), (capture.wave.rate / channel.width).toInt())
      val best = (7..12).mapNotNull { Sweeps(wave, it).findStart() }.maxByOrNull { it.purity } ?: continue
      val network = networkFrom(best.sync)
      val sighting = Sighting("${channel.hz} ${best.factor} ${best.sync}", network, megahertz(channel.hz), capture.level(best.power))
      sighting.facts["Spreading factor"] = "SF" + best.factor
      sighting.facts["Bandwidth"] = "${channel.width / 1000} kHz"
      sighting.facts["Network word"] = "0x%02X".format(best.sync)
      found[sighting.key] = sighting
    }
    return found.values.toList()
  }

  private fun networkFrom(sync: Int): String {
    if (sync == 0x34) return "LoRaWAN"
    if (sync == 0x2b) return "Meshtastic"
    if (sync == 0x12) return "Private LoRa"
    return "LoRa"
  }
}

class LoraStart(val factor: Int, val sync: Int, val purity: Double, val power: Double)

// Looks through a channel for sweeps of one length.
class Sweeps(private val wave: Wave, private val factor: Int) {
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
      val same = isNear(tone.bin, before) && tone.standsOut > LORA_STANDS_OUT
      repeats = if (same) repeats + 1 else 0
      before = tone.bin
      if (repeats < LORA_REPEATS - 1) continue
      return readSync((block + 1) * size - tone.bin, tone)
    }
    return null
  }

  // The opening sweeps are followed by two more that start part way up, by eight steps for each unit of the sync word.
  private fun readSync(aligned: Int, opening: Tone): LoraStart? {
    var start = aligned
    while (start + 2 * size <= wave.size) {
      val first = toneAt(start)
      if (isNear(first.bin, 0)) {
        start = start + size
        continue
      }
      val second = toneAt(start + size)
      val sync = nibble(first.bin) * 16 + nibble(second.bin)
      return LoraStart(factor, sync, opening.standsOut / size, opening.power.toDouble() / size / size)
    }
    return null
  }

  private fun nibble(bin: Int): Int {
    return (bin + 4) / 8 and 15
  }

  private fun isNear(bin: Int, other: Int): Boolean {
    val apart = abs(bin - other)
    return apart <= 1 || apart == size - 1
  }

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

fun sweepAngle(n: Int, size: Int): Double {
  return PI * (n.toDouble() * n / size - n) % (2 * PI)
}
