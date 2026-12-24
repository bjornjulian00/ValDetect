package nl.valdetect

import java.util.Random
import kotlin.math.*

// Pretend air to put pretend signals in. Levels are in dB, where 0 is as loud as the dongle can take.
class Air(private val hz: Int, private val rate: Int, seconds: Double, noise: Double = -45.0) {
  private val random = Random(1)
  private val spread = sqrt(10.0.pow(noise / 10) / 2)
  private val i = DoubleArray((rate * seconds).toInt()) { random.nextGaussian() * spread }
  private val q = DoubleArray(i.size) { random.nextGaussian() * spread }

  // The signal is stretched from its own rate to ours in straight lines between its samples.
  fun add(signal: Wave, at: Int, level: Double, from: Double = 0.0) {
    val size = 10.0.pow(level / 20)
    val first = (from * rate).toInt()
    for (n in first until i.size) {
      val place = (n - first) * signal.rate / rate
      val before = place.toInt()
      if (before + 1 >= signal.size) return
      val part = place - before
      val a = signal.i[before] * (1 - part) + signal.i[before + 1] * part
      val b = signal.q[before] * (1 - part) + signal.q[before + 1] * part
      val angle = 2 * PI * ((at - hz).toDouble() * n / rate % 1.0)
      i[n] += size * (a * cos(angle) - b * sin(angle))
      q[n] += size * (a * sin(angle) + b * cos(angle))
    }
  }

  // Goes through bytes, so a test sees the same rounding the dongle gives.
  fun capture(): Capture {
    val bytes = ByteArray(2 * i.size)
    for (n in i.indices) {
      bytes[2 * n] = byteFrom(i[n])
      bytes[2 * n + 1] = byteFrom(q[n])
    }
    return captureFrom(bytes, hz, rate, 0)
  }

  private fun byteFrom(value: Double) = (value * 127.5 + 127.5).roundToInt().coerceIn(0, 255).toByte()
}

// Turns "how many Hz off the middle at each moment" into a signal.
fun transmitFm(shifts: DoubleArray, rate: Double): Wave {
  val i = FloatArray(shifts.size)
  val q = FloatArray(shifts.size)
  var angle = 0.0
  for (n in shifts.indices) {
    angle = (angle + 2 * PI * shifts[n] / rate) % (2 * PI)
    i[n] = cos(angle).toFloat()
    q[n] = sin(angle).toFloat()
  }
  return Wave(i, q, rate)
}

// One value per symbol, spaced out and then rounded off with a filter.
fun shape(symbols: DoubleArray, samples: Int, filter: FloatArray): DoubleArray {
  val spaced = FloatArray(symbols.size * samples) { if (it % samples == 0) (symbols[it / samples] * samples).toFloat() else 0f }
  return smooth(spaced, filter).map { it.toDouble() }.toDoubleArray()
}

// The same, but each value lasts for all of its symbol.
fun hold(symbols: List<Double>, samples: Int, filter: FloatArray): DoubleArray {
  val held = FloatArray(symbols.size * samples) { symbols[it / samples].toFloat() }
  return smooth(held, filter).map { it.toDouble() }.toDoubleArray()
}

// Two bits at a time, each pair as one of four steps off the middle. That is how DMR does it, and many others.
fun fourSteps(bits: IntArray): Wave {
  val steps = doubleArrayOf(648.0, 1944.0, -648.0, -1944.0)
  val symbols = DoubleArray(bits.size / 2) { steps[bits[2 * it] * 2 + bits[2 * it + 1]] }
  return transmitFm(shape(symbols, 10, rootCosine(0.2, 10, 8)), 48_000.0)
}

fun bits(hex: String) = bitsOf(hex.chunked(2).map { it.toInt(16) }).joinToString("")

// Bits as the steps a transmitter takes for them.
fun written(bits: String, zero: String, one: String) = bits.map { if (it == '1') one else zero }.joinToString("")

fun randomBits(count: Int, seed: Long): IntArray {
  val random = Random(seed)
  return IntArray(count) { random.nextInt(2) }
}

fun convolve(bits: IntArray, codes: IntArray): IntArray {
  val out = IntArray(bits.size * codes.size)
  var history = 0
  for (n in bits.indices) {
    history = (history shl 1) or bits[n]
    for (k in codes.indices) out[n * codes.size + k] = Integer.bitCount(history and codes[k]) and 1
  }
  return out
}
