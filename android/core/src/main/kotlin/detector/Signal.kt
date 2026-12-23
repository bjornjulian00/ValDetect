package detector

import kotlin.math.log10

// Radio samples come in pairs, i and q. The rate is pairs a second.
class Wave(val i: FloatArray, val q: FloatArray, val rate: Double) {
  val size = i.size
}

class Capture(val wave: Wave, val hz: Int, val gain: Int) {
  fun offsetOf(target: Int): Double {
    return (target - hz).toDouble()
  }

  // Our own gain is taken back off, so levels on different bands compare.
  fun level(power: Double): Int {
    return decibels(power) - gain / 10
  }
}

fun captureFrom(bytes: ByteArray, hz: Int, rate: Int, gain: Int): Capture {
  val i = FloatArray(bytes.size / 2) { sampleFrom(bytes[2 * it]) }
  val q = FloatArray(bytes.size / 2) { sampleFrom(bytes[2 * it + 1]) }
  return Capture(Wave(i, q, rate.toDouble()), hz, gain)
}

// The dongle sends 0 to 255, with silence in the middle.
private fun sampleFrom(byte: Byte): Float {
  return ((byte.toInt() and 0xff) - 127.5f) / 127.5f
}

fun decibels(power: Double): Int {
  return Math.round(10 * log10(power + 1e-12)).toInt()
}
