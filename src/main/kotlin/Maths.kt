package nl.valdetect

import java.util.concurrent.ConcurrentHashMap
import kotlin.math.*

// Radio samples come in pairs, i and q. The rate is pairs a second.
class Wave(val i: FloatArray, val q: FloatArray, val rate: Double) {
  val size = i.size

  fun part(from: Int, until: Int) = Wave(i.copyOfRange(from, until), q.copyOfRange(from, until), rate)
}

const val BLOCK = 1_024     // Samples, half a millisecond at two million a second
const val BURST_MARGIN = 3  // Blocks of quiet to keep on both sides, as a message can end in silence

// A stretch in which a channel is loud, in blocks.
class Burst(val hz: Int, val start: Int, val end: Int, val power: Double)

class Capture(val wave: Wave, val hz: Int, private val gain: Int) {
  private val blocks by lazy { List(wave.size / BLOCK) { spectrumOf(wave.part(it * BLOCK, (it + 1) * BLOCK), BLOCK) } }

  fun offsetOf(target: Int) = (target - hz).toDouble()

  fun covers(target: Int) = abs(offsetOf(target)) < wave.rate * 0.45

  fun channel(target: Int, width: Double, shrink: Int) = channel(wave, offsetOf(target), width, shrink)

  fun powersAt(target: Int, width: Double) = blocks.map { it.powerAt(offsetOf(target), width) }

  // Where a channel gets so many times louder than when it is quiet. A gap of only a few blocks does not end a burst.
  fun burstsAt(target: Int, width: Double, times: Double, gap: Int): List<Burst> {
    val powers = powersAt(target, width)
    val loud = times * powers.sorted().getOrElse(powers.size / 4) { 0.0 }
    val runs = ArrayList<IntRange>()
    for (block in powers.indices.filter { powers[it] > loud }) {
      val isSame = runs.isNotEmpty() && block - runs.last().last <= gap
      runs.add(if (isSame) runs.removeLast().first..block else block..block)
    }
    return runs.map { run -> Burst(target, run.first, run.last + 1, run.maxOf { powers[it] }) }
  }

  fun cut(burst: Burst, width: Double, rate: Double): Wave {
    val part = wave.part(maxOf(0, burst.start - BURST_MARGIN) * BLOCK, minOf(wave.size, (burst.end + BURST_MARGIN) * BLOCK))
    return channel(part, offsetOf(burst.hz), width, (wave.rate / rate).toInt())
  }

  // Our own gain is taken back off, so levels on different bands compare.
  fun level(power: Double) = decibels(power) - gain / 10
}

// The dongle sends i and q in turn, from 0 to 255 with silence in the middle.
fun captureFrom(bytes: ByteArray, hz: Int, rate: Int, gain: Int): Capture {
  fun sample(n: Int) = ((bytes[n].toInt() and 0xff) - 127.5f) / 127.5f
  val i = FloatArray(bytes.size / 2) { sample(2 * it) }
  val q = FloatArray(bytes.size / 2) { sample(2 * it + 1) }
  return Capture(Wave(i, q, rate.toDouble()), hz, gain)
}

fun decibels(power: Double) = (10 * log10(power + 1e-12)).roundToInt()

class Fourier(private val size: Int) {
  val window = FloatArray(size) { (0.5 - 0.5 * cos(2 * PI * it / size)).toFloat() }
  private val cosines = FloatArray(size / 2) { cos(2 * PI * it / size).toFloat() }
  private val sines = FloatArray(size / 2) { sin(2 * PI * it / size).toFloat() }

  fun forward(i: FloatArray, q: FloatArray) {
    shuffle(i)
    shuffle(q)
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

  fun backward(i: FloatArray, q: FloatArray) = forward(q, i)  // Swapping the two halves of each pair runs it in reverse

  // Swaps every sample with the one whose number has the same bits in reverse.
  private fun shuffle(samples: FloatArray) {
    for (a in 1 until size) {
      val b = Integer.reverse(a) ushr (32 - Integer.numberOfTrailingZeros(size))
      if (a < b) samples[a] = samples[b].also { samples[b] = samples[a] }
    }
  }
}

const val ROUNDING = 1e-5  // The noise from fitting each sample in eight bits, all there is with nothing plugged in

class Spectrum(private val power: FloatArray, val binHz: Double) {
  val floor by lazy { power.sorted()[power.size / 4].toDouble() }  // A quarter of the way up is empty air, even on a busy band

  private fun binAt(offset: Double) = (offset / binHz).roundToInt() + power.size / 2

  fun powerAt(offset: Double, width: Double): Double {
    val bins = maxOf(0, binAt(offset - width / 2))..minOf(power.size - 1, binAt(offset + width / 2))
    return bins.sumOf { power[it].toDouble() }
  }

  fun aboveFloor(offset: Double, width: Double): Int {
    val quietest = maxOf(floor, ROUNDING / power.size)
    return decibels(powerAt(offset, width) / (quietest * (width / binHz + 1)))
  }
}

private val fouriers = ConcurrentHashMap<Int, Fourier>()

fun spectrumOf(wave: Wave, size: Int): Spectrum {
  val fourier = fouriers.computeIfAbsent(size, ::Fourier)
  val window = fourier.window
  val blocks = wave.size / size
  val scale = window.sumOf { (it * it).toDouble() } * size * blocks
  val power = FloatArray(size)
  for (block in 0 until blocks) {
    val i = FloatArray(size) { wave.i[block * size + it] * window[it] }
    val q = FloatArray(size) { wave.q[block * size + it] * window[it] }
    fourier.forward(i, q)
    for (n in 0 until size) {
      val bin = (n + size / 2) % size
      power[bin] = power[bin] + ((i[n] * i[n] + q[n] * q[n]) / scale).toFloat()
    }
  }
  return Spectrum(power, wave.rate / size)
}

// A filter with this shape around its middle, that leaves a steady signal as loud as it was.
private fun filterOf(taps: Int, shape: (Double) -> Double): FloatArray {
  val values = DoubleArray(taps) { shape(it - (taps - 1) / 2.0) }
  val sum = values.sum()
  return FloatArray(taps) { (values[it] / sum).toFloat() }
}

fun lowPass(cutoff: Double, rate: Double, taps: Int) = filterOf(taps) { x ->
  val value = if (x == 0.0) 2 * cutoff / rate else sin(2 * PI * cutoff / rate * x) / (PI * x)
  value * (0.54 + 0.46 * cos(2 * PI * x / (taps - 1)))
}

fun rootCosine(rollOff: Double, samplesPerSymbol: Int, symbols: Int) = filterOf(symbols * samplesPerSymbol + 1) { x ->
  val t = x / samplesPerSymbol
  val edge = 4 * rollOff * t
  when {
    t == 0.0 -> 1 + rollOff * (4 / PI - 1)
    abs(abs(edge) - 1) < 1e-9 ->  // The formula divides by zero here, so use its limit
      rollOff / sqrt(2.0) * ((1 + 2 / PI) * sin(PI / (4 * rollOff)) + (1 - 2 / PI) * cos(PI / (4 * rollOff)))
    else -> (sin(PI * t * (1 - rollOff)) + edge * cos(PI * t * (1 + rollOff))) / (PI * t * (1 - edge * edge))
  }
}

fun smooth(samples: FloatArray, filter: FloatArray): FloatArray {
  val half = filter.size / 2
  return FloatArray(samples.size) { n ->
    var sum = 0f
    for (tap in maxOf(0, half - n) until minOf(filter.size, samples.size + half - n)) sum = sum + samples[n + tap - half] * filter[tap]
    sum
  }
}

fun smooth(wave: Wave, filter: FloatArray) = Wave(smooth(wave.i, filter), smooth(wave.q, filter), wave.rate)

fun averaged(samples: FloatArray, count: Int) = smooth(samples, FloatArray(count) { 1f / count })

fun blocksOf(samples: FloatArray, size: Int) = List(samples.size / size) { samples.copyOfRange(it * size, (it + 1) * size) }

// The sum of the first so many samples, for every count. Two of these tell the sum of all that lies between.
fun sumsOf(samples: FloatArray): DoubleArray {
  val sums = DoubleArray(samples.size + 1)
  for (n in samples.indices) sums[n + 1] = sums[n] + samples[n]
  return sums
}

// Cuts a channel out of a wave, moves it to the middle and keeps only as many samples as it needs.
fun channel(wave: Wave, offset: Double, width: Double, shrink: Int, taps: Int = 4 * shrink + 1): Wave {
  val filter = lowPass(width / 2, wave.rate, taps)
  val turn = -2 * PI * offset / wave.rate
  val tapI = FloatArray(taps) { (filter[it] * cos(turn * it)).toFloat() }  // Turning the filter instead saves doing every sample
  val tapQ = FloatArray(taps) { (filter[it] * sin(turn * it)).toFloat() }
  val outI = FloatArray(maxOf(0, (wave.size - taps) / shrink))
  val outQ = FloatArray(outI.size)
  for (n in outI.indices) {
    var i = 0f
    var q = 0f
    for (tap in 0 until taps) {
      val a = wave.i[n * shrink + tap]
      val b = wave.q[n * shrink + tap]
      i = i + a * tapI[tap] - b * tapQ[tap]
      q = q + a * tapQ[tap] + b * tapI[tap]
    }
    outI[n] = i
    outQ[n] = q
  }
  return turned(Wave(outI, outQ, wave.rate / shrink)) { turn * (it * shrink) % (2 * PI) }
}

// Turns each sample by an angle of its own.
inline fun turned(wave: Wave, angleAt: (Int) -> Double): Wave {
  val i = FloatArray(wave.size)
  val q = FloatArray(wave.size)
  for (n in 0 until wave.size) {
    val angle = angleAt(n)
    val c = cos(angle)
    val s = sin(angle)
    i[n] = (wave.i[n] * c - wave.q[n] * s).toFloat()
    q[n] = (wave.i[n] * s + wave.q[n] * c).toFloat()
  }
  return Wave(i, q, wave.rate)
}

// How far each sample turned from the one so many before it, and how strong the two were.
fun turnsOf(wave: Wave, apart: Int): Wave {
  val i = FloatArray(wave.size)
  val q = FloatArray(wave.size)
  for (n in apart until wave.size) {
    i[n] = wave.i[n] * wave.i[n - apart] + wave.q[n] * wave.q[n - apart]
    q[n] = wave.q[n] * wave.i[n - apart] - wave.i[n] * wave.q[n - apart]
  }
  return Wave(i, q, wave.rate)
}

fun frequencyOf(wave: Wave): FloatArray {
  val turns = turnsOf(wave, 1)
  return FloatArray(wave.size) { (atan2(turns.q[it], turns.i[it]) * wave.rate / (2 * PI)).toFloat() }
}

fun strengthOf(wave: Wave) = FloatArray(wave.size) { sqrt(wave.i[it] * wave.i[it] + wave.q[it] * wave.q[it]) }

fun powerOf(wave: Wave, start: Int, count: Int): Double {
  var sum = 0.0
  for (n in start until start + count) sum = sum + wave.i[n] * wave.i[n] + wave.q[n] * wave.q[n]
  return sum / maxOf(1, count)
}

// The loudest twentieth of a second, as many signals are only there for part of a capture.
fun loudestPower(wave: Wave): Double {
  val block = minOf(wave.size, (wave.rate / 20).toInt())
  return (0..wave.size - block step maxOf(1, block)).maxOf { powerOf(wave, it, block) }
}

// How much of the samples is one tone, from 0 to 1.
fun toneShare(samples: FloatArray, hz: Double, rate: Double): Double {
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

// Reads the bits after a known pattern, which may arrive upside down. Cheap transmitters run a few percent fast or slow, so
// each change of level is used to put us back in step and to learn how long their steps are.
fun bitsAfter(samples: FloatArray, start: Int, spacing: Double, pattern: String, count: Int): IntArray? {
  val known = pattern.indices.map { samples[start + (it * spacing).toInt()] }
  val middle = (known.max() + known.min()) / 2
  val isUpsideDown = likeness(samples, start, spacing, pattern) < 0
  var step = spacing
  var place = start + pattern.length * step
  var before = samples[(place - step).toInt()] > middle
  val bits = IntArray(count)
  for (n in 0 until count) {
    if (place + step >= samples.size) return null
    val now = samples[place.toInt()] > middle
    bits[n] = if (now != isUpsideDown) 1 else 0
    if (now != before) {
      var change = (place - step).toInt()
      while (samples[change] > middle == before) change = change + 1
      val late = change - (place - step / 2)
      place = place + 0.2 * late
      step = step + 0.02 * late
    }
    before = now
    place = place + step
  }
  return bits
}

// Tries every place for a message, and skips the ones it finds.
inline fun <T : Any> messagesIn(places: Int, length: Int, read: (Int) -> T?): List<T> {
  val found = ArrayList<T>()
  var start = 0
  while (start < places) {
    val message = read(start)
    if (message != null) found.add(message)
    start = start + if (message == null) 1 else length
  }
  return found
}

fun numberFrom(bits: IntArray, start: Int, count: Int) = (start until start + count).fold(0) { number, n -> number * 2 + bits[n] }

fun bitsOf(text: String) = IntArray(text.length) { text[it] - '0' }

fun bitsOf(number: Long, count: Int) = IntArray(count) { ((number shr (count - 1 - it)) and 1).toInt() }

fun bitsOf(bytes: List<Int>) = bytes.flatMap { bitsOf(it.toLong(), 8).toList() }.toIntArray()

fun bytesOf(bits: IntArray) = List(bits.size / 8) { numberFrom(bits, 8 * it, 8) }

fun hex(bytes: List<Int>) = bytes.joinToString("") { "%02X".format(it) }

// What is left after dividing by a polynomial, which is how most check sums work.
fun remainder(bits: IntArray, start: Int, count: Int, polynomial: Int, width: Int, first: Int): Int {
  var register = first
  val top = 1 shl (width - 1)
  for (n in start until start + count) {
    val carry = (register and top != 0) != (bits[n] == 1)
    register = (register shl 1) and ((1 shl width) - 1)
    if (carry) register = register xor polynomial
  }
  return register
}

const val UNKNOWN = -1

// Undoes a convolutional code: of every message that could have been sent, picks the one closest to what arrived.
// Each code is a mask over the newest bit and the ones before it, newest lowest. The message must end in zeros.
fun mostLikely(received: IntArray, codes: IntArray): IntArray {
  val states = Integer.highestOneBit(codes.max())
  val steps = received.size / codes.size
  var errors = IntArray(states) { if (it == 0) 0 else 1_000_000 }
  val cameFrom = Array(steps) { IntArray(states) }
  for (step in 0 until steps) {
    val next = IntArray(states) { Int.MAX_VALUE }
    for (history in 0 until 2 * states) {
      val state = history / 2
      val after = history % states
      val cost = errors[state] + codes.indices.count {
        val arrived = received[step * codes.size + it]
        arrived != UNKNOWN && arrived != Integer.bitCount(history and codes[it]) % 2
      }
      if (cost >= next[after]) continue
      next[after] = cost
      cameFrom[step][after] = state
    }
    errors = next
  }
  val message = IntArray(steps)
  var state = 0
  for (step in steps - 1 downTo 0) {
    message[step] = state and 1
    state = cameFrom[step][state]
  }
  return message
}
