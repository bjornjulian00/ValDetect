package detector

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

class Fourier(val size: Int) {
  private val cosines = FloatArray(size / 2) { cos(2 * PI * it / size).toFloat() }
  private val sines = FloatArray(size / 2) { sin(2 * PI * it / size).toFloat() }

  fun forward(i: FloatArray, q: FloatArray) {
    shuffle(i, q)
    var half = 1
    while (half < size) {
      val stride = size / (2 * half)
      for (start in 0 until size step 2 * half) {
        for (n in 0 until half) {
          val c = cosines[n * stride]
          val s = sines[n * stride]
          val a = start + n
          val b = a + half
          val real = i[b] * c + q[b] * s
          val imaginary = q[b] * c - i[b] * s
          i[b] = i[a] - real
          q[b] = q[a] - imaginary
          i[a] = i[a] + real
          q[a] = q[a] + imaginary
        }
      }
      half = half * 2
    }
  }

  fun backward(i: FloatArray, q: FloatArray) {
    forward(q, i)  // Swapping the two halves of each pair runs it in reverse
  }

  private fun shuffle(i: FloatArray, q: FloatArray) {
    var b = 0
    for (a in 1 until size) {
      var bit = size / 2
      while (b and bit != 0) {
        b = b xor bit
        bit = bit / 2
      }
      b = b or bit
      if (a >= b) continue
      val real = i[a]
      val imaginary = q[a]
      i[a] = i[b]
      q[a] = q[b]
      i[b] = real
      q[b] = imaginary
    }
  }
}

const val ROUNDING = 1e-5  // The noise from fitting each sample in eight bits, all there is with nothing plugged in

class Spectrum(val power: FloatArray, val binHz: Double) {
  val floor = power.sorted()[power.size / 4].toDouble()  // A quarter of the way up is empty air, even on a busy band

  private fun binAt(offset: Double): Int {
    return Math.round(offset / binHz).toInt() + power.size / 2
  }

  fun powerAt(offset: Double, width: Double): Double {
    val from = maxOf(0, binAt(offset - width / 2))
    val to = minOf(power.size - 1, binAt(offset + width / 2))
    var sum = 0.0
    for (bin in from..to) sum = sum + power[bin]
    return sum
  }

  fun aboveFloor(offset: Double, width: Double): Int {
    val quietest = maxOf(floor, ROUNDING / power.size)
    return decibels(powerAt(offset, width) / (quietest * (width / binHz + 1)))
  }
}

fun spectrumOf(wave: Wave, size: Int): Spectrum {
  val fourier = Fourier(size)
  val window = FloatArray(size) { (0.5 - 0.5 * cos(2 * PI * it / size)).toFloat() }
  var windowPower = 0.0
  for (weight in window) windowPower = windowPower + weight * weight
  val power = FloatArray(size)
  val blocks = wave.size / size
  val i = FloatArray(size)
  val q = FloatArray(size)
  for (block in 0 until blocks) {
    for (n in 0 until size) {
      i[n] = wave.i[block * size + n] * window[n]
      q[n] = wave.q[block * size + n] * window[n]
    }
    fourier.forward(i, q)
    for (n in 0 until size) {
      val bin = (n + size / 2) % size
      power[bin] = power[bin] + ((i[n] * i[n] + q[n] * q[n]) / (windowPower * size * blocks)).toFloat()
    }
  }
  return Spectrum(power, wave.rate / size)
}

fun lowPass(cutoff: Double, rate: Double, taps: Int): FloatArray {
  val filter = FloatArray(taps)
  var sum = 0.0
  for (n in 0 until taps) {
    val x = n - (taps - 1) / 2.0
    var value = 2 * cutoff / rate
    if (x != 0.0) value = sin(2 * PI * cutoff / rate * x) / (PI * x)
    val faded = value * (0.54 - 0.46 * cos(2 * PI * n / (taps - 1)))
    filter[n] = faded.toFloat()
    sum = sum + faded
  }
  for (n in 0 until taps) filter[n] = (filter[n] / sum).toFloat()
  return filter
}

fun rootCosine(rollOff: Double, samplesPerSymbol: Int, symbols: Int): FloatArray {
  val taps = symbols * samplesPerSymbol + 1
  val filter = FloatArray(taps)
  var sum = 0.0
  for (n in 0 until taps) {
    val t = (n - (taps - 1) / 2.0) / samplesPerSymbol
    val edge = 4 * rollOff * t
    var value = 0.0
    if (t == 0.0) value = 1 + rollOff * (4 / PI - 1)
    if (t != 0.0 && abs(abs(edge) - 1) < 1e-9) {  // The formula divides by zero here, so use its limit
      value = rollOff / sqrt(2.0) * ((1 + 2 / PI) * sin(PI / (4 * rollOff)) + (1 - 2 / PI) * cos(PI / (4 * rollOff)))
    }
    if (t != 0.0 && abs(abs(edge) - 1) >= 1e-9) {
      value = (sin(PI * t * (1 - rollOff)) + edge * cos(PI * t * (1 + rollOff))) / (PI * t * (1 - edge * edge))
    }
    filter[n] = value.toFloat()
    sum = sum + value
  }
  for (n in 0 until taps) filter[n] = (filter[n] / sum).toFloat()
  return filter
}

fun smooth(samples: FloatArray, filter: FloatArray): FloatArray {
  val half = filter.size / 2
  val out = FloatArray(samples.size)
  for (n in samples.indices) {
    val from = maxOf(0, half - n)
    val to = minOf(filter.size, samples.size + half - n)
    var sum = 0f
    for (tap in from until to) sum = sum + samples[n + tap - half] * filter[tap]
    out[n] = sum
  }
  return out
}

fun smooth(wave: Wave, filter: FloatArray): Wave {
  return Wave(smooth(wave.i, filter), smooth(wave.q, filter), wave.rate)
}

fun channel(wave: Wave, offset: Double, width: Double, shrink: Int, taps: Int = 4 * shrink + 1): Wave {
  val filter = lowPass(width / 2, wave.rate, taps)
  val turn = -2 * PI * offset / wave.rate
  val tapI = FloatArray(filter.size) { (filter[it] * cos(turn * it)).toFloat() }  // Turning the filter instead saves doing every sample
  val tapQ = FloatArray(filter.size) { (filter[it] * sin(turn * it)).toFloat() }
  val count = maxOf(0, (wave.size - filter.size) / shrink)
  val outI = FloatArray(count)
  val outQ = FloatArray(count)
  for (n in 0 until count) {
    val start = n * shrink
    var i = 0f
    var q = 0f
    for (tap in filter.indices) {
      val a = wave.i[start + tap]
      val b = wave.q[start + tap]
      i = i + a * tapI[tap] - b * tapQ[tap]
      q = q + a * tapQ[tap] + b * tapI[tap]
    }
    val angle = (turn * start) % (2 * PI)
    val c = cos(angle).toFloat()
    val s = sin(angle).toFloat()
    outI[n] = i * c - q * s
    outQ[n] = i * s + q * c
  }
  return Wave(outI, outQ, wave.rate / shrink)
}

// The loudest twentieth of a second, as many signals are only there for part of a capture.
fun loudestPower(wave: Wave): Double {
  val block = minOf(wave.size, (wave.rate / 20).toInt())
  var loudest = 0.0
  for (start in 0..wave.size - block step maxOf(1, block)) {
    var sum = 0.0
    for (n in start until start + block) sum = sum + wave.i[n] * wave.i[n] + wave.q[n] * wave.q[n]
    loudest = maxOf(loudest, sum / block)
  }
  return loudest
}

fun frequencyOf(wave: Wave): FloatArray {
  val out = FloatArray(wave.size)
  for (n in 1 until wave.size) {
    val i = wave.i[n] * wave.i[n - 1] + wave.q[n] * wave.q[n - 1]
    val q = wave.q[n] * wave.i[n - 1] - wave.i[n] * wave.q[n - 1]
    out[n] = (atan2(q, i) * wave.rate / (2 * PI)).toFloat()
  }
  return out
}

fun strengthOf(wave: Wave): FloatArray {
  return FloatArray(wave.size) { sqrt(wave.i[it] * wave.i[it] + wave.q[it] * wave.q[it]) }
}

fun toneStrength(samples: FloatArray, hz: Double, rate: Double): Double {
  var i = 0.0
  var q = 0.0
  var total = 0.0
  for (n in samples.indices) {
    val angle = 2 * PI * hz * n / rate
    i = i + samples[n] * cos(angle)
    q = q + samples[n] * sin(angle)
    total = total + samples[n] * samples[n]
  }
  return 2 * (i * i + q * q) / (samples.size * total + 1e-12)
}

// How closely the samples follow a pattern of ones and zeros, from -1 for its opposite to 1. How loud they are and
// where their middle lies make no difference.
fun likeness(samples: FloatArray, start: Int, spacing: Double, pattern: String): Double {
  var match = 0.0
  var sum = 0.0
  var squares = 0.0
  var ones = 0
  for (n in pattern.indices) {
    val value = samples[start + (n * spacing).toInt()].toDouble()
    val sign = if (pattern[n] == '1') 1 else -1
    match = match + sign * value
    sum = sum + value
    squares = squares + value * value
    ones = ones + sign
  }
  val middle = sum / pattern.length
  val even = pattern.length - ones.toDouble() * ones / pattern.length
  return (match - middle * ones) / sqrt((squares - sum * middle) * even + 1e-9)
}

// Reads bits after a known pattern. Cheap transmitters run a little fast or slow, so each change of level is used to
// put us back in step.
fun bitsAfter(samples: FloatArray, start: Int, spacing: Double, pattern: String, count: Int): IntArray? {
  val known = pattern.indices.map { samples[start + (it * spacing).toInt()] }
  val middle = (known.max() + known.min()) / 2
  var place = start + pattern.length * spacing
  var before = samples[(place - spacing).toInt()] > middle
  val bits = IntArray(count)
  for (n in 0 until count) {
    if (place + spacing >= samples.size) return null
    val now = samples[place.toInt()] > middle
    bits[n] = if (now) 1 else 0
    if (now != before) {
      var change = (place - spacing).toInt()
      while (samples[change] > middle == before) change = change + 1
      place = place + 0.2 * (change - (place - spacing / 2))
    }
    before = now
    place = place + spacing
  }
  return bits
}

fun numberFrom(bits: IntArray, start: Int, count: Int): Int {
  var number = 0
  for (n in start until start + count) number = number * 2 + bits[n]
  return number
}

fun remainder(bits: IntArray, start: Int, count: Int, polynomial: Int, width: Int, first: Int): Int {
  var register = first
  val top = 1 shl (width - 1)
  val mask = (1 shl width) - 1
  for (n in start until start + count) {
    val carry = (register and top != 0) != (bits[n] == 1)
    register = (register shl 1) and mask
    if (carry) register = register xor polynomial
  }
  return register
}

fun bitsOf(number: Long, count: Int): IntArray {
  return IntArray(count) { ((number shr (count - 1 - it)) and 1).toInt() }
}
