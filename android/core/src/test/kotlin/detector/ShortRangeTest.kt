package detector

import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals

class ShortRangeTest {
  private fun fsk(bits: IntArray, samples: Int, shift: Double, rate: Double): Wave {
    val held = FloatArray(bits.size * samples) { (if (bits[it / samples] == 1) shift else -shift).toFloat() }
    return transmitFm(smooth(held, FloatArray(5) { 0.2f }).map { it.toDouble() }.toDoubleArray(), rate)
  }

  private fun bitsOf(text: String): IntArray {
    return IntArray(text.length) { text[it] - '0' }
  }

  private fun bitsFrom(bytes: List<Int>): IntArray {
    return bytes.flatMap { bitsOf(it.toLong(), 8).toList() }.toIntArray()
  }

  @Test
  fun readsAWaterMeter() {
    val header = listOf(0x2e, 0x44, 0xb4, 0x09, 0x70, 0x12, 0x16, 0x18, 0x13, 0x07)
    val check = remainder(bitsFrom(header), 0, 80, 0x3d65, 16, 0) xor 0xffff
    val halves = (header + listOf(check shr 8, check and 0xff)).flatMap { listOf(it shr 4, it and 15) }
    val chips = "01".repeat(20) + "0000111101" + halves.joinToString("") { THREE_OF_SIX[it].toString(2).padStart(6, '0') } + "0011".repeat(100)
    val air = Air(868_950_000, 2_000_000, 0.1)
    air.add(fsk(bitsOf(chips), 5, 50_000.0, 515_000.0), 868_955_000, -25.0, 0.02)
    val found = Meters("Meters").detect(air.capture()).single()
    assertEquals("Water meter", found.name)
    assertEquals("BMT 18161270", found.where)
  }

  @Test
  fun readsBothKindsOfZWave() {
    val short = listOf(0xc0, 0xff, 0xee, 0x01, 0x05, 0x41, 0x03, 0x0c, 0x01, 0x20, 0x01)
    val long = listOf(0xc0, 0xff, 0xee, 0x01, 0x07, 0x41, 0x03, 0x0d, 0x11, 0xff, 0x20)
    val check = remainder(bitsFrom(long), 0, 88, 0x1021, 16, 0x1d0f)
    val start = List(10) { 0x55 } + 0xf0
    val air = Air(868_950_000, 2_000_000, 0.1)
    air.add(fsk(bitsFrom(start + short + short.fold(0xff) { a, b -> a xor b } + 0), 10, 20_000.0, 400_000.0), 868_405_000, -30.0, 0.02)
    air.add(fsk(bitsFrom(start + long + (check shr 8) + (check and 0xff) + 0), 4, 29_000.0, 400_000.0), 869_850_000, -30.0, 0.05)
    val found = SmartHome("Z-Wave").detect(air.capture())
    assertEquals(listOf("Z-Wave device 5", "Z-Wave device 7"), found.map { it.name })
    assertEquals(listOf("Home C0FFEE01", "Home C0FFEE01"), found.map { it.where })
    assertEquals(listOf("Device 1", "Everyone"), found.map { it.facts["Talking to"] })
  }

  // Eight opening sweeps, the two for the sync word, and some data. Four samples for each one LoRa needs.
  private fun lora(factor: Int, width: Int, sync: Int): Wave {
    val size = 1 shl factor
    val steps = IntArray(8) + intArrayOf(sync / 16 * 8, sync % 16 * 8) + IntArray(12) { (it * 37 + 11) % size }
    val shifts = steps.flatMap { step -> (0 until 4 * size).map { ((it / 4.0 + step) % size / size - 0.5) * width } }
    return transmitFm(shifts.toDoubleArray(), 4.0 * width)
  }

  @Test
  fun findsLoraBelowTheNoise() {
    val channels = listOf(LoraChannel(868_100_000, 125_000), LoraChannel(869_525_000, 250_000))
    val air = Air(868_950_000, 2_000_000, 1.0, -30.0)
    air.add(lora(9, 125_000, 0x34), 868_101_500, -45.0, 0.1)
    air.add(lora(11, 250_000, 0x2b), 869_523_000, -48.0, 0.2)
    val found = Lora("LoRa", channels).detect(air.capture())
    assertEquals(listOf("LoRaWAN", "Meshtastic"), found.map { it.name })
    assertEquals(listOf("SF9", "SF11"), found.map { it.facts["Spreading factor"] })
  }

  @Test
  fun listsEachSignalOnce() {
    val air = Air(868_950_000, 2_000_000, 1.0)
    air.add(lora(10, 250_000, 0x12), 869_525_000, -15.0, 0.1)
    val capture = air.capture()
    val stop = STOPS.first { it.hz == 868_950_000 }
    assertEquals(listOf("Private LoRa"), stop.detectors.flatMap { it.detect(capture) }.map { it.name })
  }

  @Test
  fun tellsRemotesFromSensors() {
    val key = randomBits(24, 4).flatMap { if (it == 1) listOf(1, 1, 1, 0) else listOf(1, 0, 0, 0) }
    val remote = Wave(FloatArray(96 * 100) { key[it / 100].toFloat() }, FloatArray(96 * 100), 250_000.0)
    val air = Air(433_920_000, 2_000_000, 0.5)
    air.add(remote, 433_920_000, -20.0, 0.1)
    air.add(remote, 433_920_000, -20.0, 0.2)
    air.add(fsk(randomBits(300, 8), 25, 35_000.0, 250_000.0), 434_400_000, -25.0, 0.3)
    val found = Bursts("Remotes", listOf(433_070_000..434_790_000), emptyList()).detect(air.capture())
    assertEquals(listOf("Remote or sensor", "Sensor"), found.map { it.name })
    assertEquals(listOf("433.92 MHz", "434.4 MHz"), found.map { it.where })
    assertEquals(listOf("400 µs", "100 µs"), found.map { it.facts["Shortest pulse"] })
    assertEquals("2 in a row", found[0].facts["Bursts"])
  }
}
