package nl.valdetect

import kotlin.test.*

class ShortRangeTest {
  private fun fsk(bits: IntArray, samples: Int, shift: Double, rate: Double): Wave {
    return transmitFm(hold(bits.map { if (it == 1) shift else -shift }, samples, FloatArray(5) { 0.2f }), rate)
  }

  private fun meterThatSends(reading: String): Sighting {
    val parts = listOf("2e44b409701216181307", reading.padEnd(32, '0')).map { part -> part.chunked(2).map { it.toInt(16) } }
    val sent = parts.flatMap { part ->
      val check = remainder(bitsOf(part), 0, 8 * part.size, 0x3d65, 16, 0) xor 0xffff
      part + (check shr 8) + (check and 0xff)
    }
    val sixes = sent.flatMap { listOf(it shr 4, it and 15) }.joinToString("") { THREE_OF_SIX[it].toString(2).padStart(6, '0') }
    val air = Air(868_950_000, 2_000_000, 0.1)
    air.add(fsk(bitsOf("01".repeat(20) + "0000111101" + sixes + "0011".repeat(100)), 5, 50_000.0, 515_000.0), 868_955_000, -25.0, 0.02)
    return Meters("Meters").detect(air.capture()).single()
  }

  @Test
  fun readsAWaterMeter() {
    val found = meterThatSends("7a31004005")
    assertEquals("Water meter", found.name)
    assertEquals("BMT 18161270", "${found.facts["Maker"]} ${found.facts["Serial number"]}")
    assertEquals(mapOf("Maker" to "BMT", "Serial number" to "18161270", "Version" to "19", "Encryption" to "AES"), found.facts)
  }

  @Test
  fun saysWhetherAMeterIsEncrypted() {
    val wanted = mapOf("780413" to "None", "7a36001000" to "None", "7277041185b4090107d0004025" to "AES", "8c00757a31004005" to "AES",
      "8d2091d37cac21" to "AES", "8d2091d37cac0157c67836001000" to "None", "900f002c25" to "AES", "a10041" to null)
    for ((reading, encryption) in wanted) assertEquals(encryption, meterThatSends(reading).facts["Encryption"], reading)
  }

  @Test
  fun readsBothKindsOfZWave() {
    val short = listOf(0xc0, 0xff, 0xee, 0x01, 0x05, 0x41, 0x03, 0x0c, 0x01, 0x20, 0x01)
    val long = listOf(0xc0, 0xff, 0xee, 0x01, 0x07, 0x41, 0x03, 0x0d, 0x11, 0xff, 0x20)
    val check = remainder(bitsOf(long), 0, 88, 0x1021, 16, 0x1d0f)
    val start = List(10) { 0x55 } + 0xf0
    val air = Air(868_950_000, 2_000_000, 0.1)
    air.add(fsk(bitsOf(start + short + short.fold(0xff) { a, b -> a xor b } + 0), 10, 20_000.0, 400_000.0), 868_405_000, -30.0, 0.02)
    val upsideDown = fsk(bitsOf(start + long + (check shr 8) + (check and 0xff) + 0), 4, -29_000.0, 400_000.0)
    air.add(upsideDown, 869_850_000, -30.0, 0.05)
    val found = BuildingControls("Controls").detect(air.capture())
    assertEquals(listOf("Z-Wave node 5", "Z-Wave node 7"), found.map { it.name })
    assertEquals(listOf("C0FFEE01", "C0FFEE01"), found.map { it.facts["Home"] })
    assertEquals(listOf("Node 1", "Broadcast"), found.map { it.facts["Recipient"] })
    assertEquals(listOf("None", "None"), found.map { it.facts["Encryption"] })
  }

  private fun checkControl(expected: List<String>, wave: Wave, hz: Int = 868_300_000) {
    val air = Air(868_950_000, 2_000_000, 0.1)
    air.add(wave, hz + 5_000, -30.0, 0.04)
    val found = BuildingControls("Controls").detect(air.capture()).single()
    assertEquals(expected, listOf(found.name) + (found.facts - "Made by").map { "${it.key} ${it.value}" })
  }

  // rtl_433 reads the same from all of these, apart from the button.
  @Test
  fun readsBuildingControls() {
    fun switching(steps: String) = Wave(FloatArray(8 * steps.length) { (steps[it / 8] - '0').toFloat() }, FloatArray(8 * steps.length), 1e6)
    fun wired(hex: String) = fsk(bitsOf(hex.chunked(2).joinToString("") { "0" + bits(it).reversed() + "1" } + "11"), 8, 30_000.0, 8 * 38_400.0)
    checkControl(listOf("EnOcean switch", "Number 0029C8A3", "Button A on", "Encryption None"), switching(
      "01010101011000010101011011100110111011101110111011011010101000101010111001011110001011010110111000101010010100"))
    checkControl(listOf("EnOcean contact", "Number 01A2B3C4", "State Closed", "Encryption None"), switching(
      "01010101011000100101101011101010101011101110101001011110011001010110001000101101111001101110111011101101010100"))
    val knx = "01".repeat(24) + "000111011010010110" + written(bits("1144ff0300c50102030420ee0011050a03e1008125d9"), "10", "01") + "0101"
    checkControl(listOf("KNX device", "Address 1.1.5", "Recipient Group 1/2/3", "Domain 00C501020304", "Battery Good", "Encryption None"),
      fsk(bitsOf(knx), 8, 60_000.0, 8 * 32_768.0))
    checkControl(listOf("Evohome controller", "Number 01:145038", "Temperature 20.5 °C, 19.1 °C", "Encryption None"),
      wired("5555555555ff00335553a96aaa96a5966a56aa96a5966a56a5aa5a69aa96aaaaaa6aaaa6aaa9aa95956a5a653555"))
    checkControl(listOf("io-homecontrol remote", "Number DACDEA", "Recipient 00003F", "Command Move to 100%", "Encryption None, but signed"),
      wired("555555555555ff33f62000003fdacdea000161c80000000bbd8aa3a9732e1026d2"), 868_950_000)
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
  fun knowsJammersFromSignals() {
    val jammers = Jammers("Jammers")
    fun found(hz: Int, signal: Wave, seconds: Double) = Air(hz, 2_000_000, 0.3).let {
      it.add(signal.part(0, (signal.rate * seconds).toInt()), hz - 50_000, -20.0)
      jammers.detect(it.capture()).map { jammer -> "${jammer.facts["Frequency"]}, ${jammer.facts["Covers"]}" }
    }
    val whistle = transmitFm(DoubleArray(700_000), 2e6)
    val sweeping = transmitFm(DoubleArray(700_000) { (it % 40 - 20) * 50_000.0 }, 2e6)
    assertEquals(emptyList(), found(QUIET_HZ, whistle, 0.0))
    assertEquals(emptyList(), found(GPS_HZ, whistle, 0.3))
    assertEquals(emptyList(), found(433_920_000, whistle, 0.2))
    assertEquals(listOf("1575.42 MHz, The whole band"), found(GPS_HZ, sweeping, 0.3))
    assertEquals(listOf("433.92 MHz, The whole band"), found(433_920_000, sweeping, 0.3))
    assertEquals(listOf("433.87 MHz, One channel"), found(433_920_000, whistle, 0.3))
  }

  @Test
  fun listsEachSignalOnce() {
    val air = Air(868_950_000, 2_000_000, 1.0)
    air.add(lora(10, 250_000, 0x12), 869_525_000, -15.0, 0.1)
    val capture = air.capture()
    val stop = SDR.stops.first { it.hz == 868_950_000 }
    assertEquals(listOf("Private LoRa"), stop.detectors.flatMap { it.detect(capture) }.map { it.name })
  }
}
