package detector

import kotlin.test.*

// Every message is written out as what the transmitter does at each step: high or low, or on and off. rtl_433 reads the same from them.
class RemotesTest {
  private val remotes = Remotes("Remotes", listOf(433_070_000..434_790_000), emptyList())

  private fun bits(hex: String) = bitsOf(hex.chunked(2).map { it.toInt(16) }).joinToString("")

  private fun written(bits: String, zero: String, one: String) = bits.map { if (it == '1') one else zero }.joinToString("")

  private fun manchester(hex: String) = written(bits(hex), "01", "10")

  private fun differential(bits: String, before: Char) = bits.fold("$before") { steps, bit ->
    val first = if (steps.last() == '1') "0" else "1"
    steps + first + if (bit == '1') first else steps.last()
  }.drop(1)

  // Sent three times, as most of them do.
  private fun heard(steps: String, micros: Int, isSwitching: Boolean): Sighting {
    val levels = hold(steps.repeat(3).map { if (it == '1') 1.0 else if (isSwitching) 0.0 else -1.0 }, micros, FloatArray(7) { 1f / 7 })
    val wave = if (!isSwitching) transmitFm(DoubleArray(levels.size) { levels[it] * 40_000 }, 1e6)
      else Wave(FloatArray(levels.size) { levels[it].toFloat() }, FloatArray(levels.size), 1e6)
    val air = Air(433_920_000, 2_000_000, 0.1 + wave.size / 1e6)
    air.add(wave, 433_927_000, -25.0, 0.05)
    return remotes.detect(air.capture()).single()
  }

  @Test
  fun readsTyreSensors() {
    fun check(cars: String, where: String, number: String, steps: String, micros: Int = 52) {
      val found = heard(steps, micros, false)
      assertEquals(listOf("Tyre sensor", cars, where, number), listOf(found.name, found.facts["Fits"], found.where, found.facts["Number"]))
    }
    val even = "01".repeat(15) + "10"
    val twos = "0011".repeat(7) + "01"
    val quick = "01" + "10".repeat(12) + "01011001"
    check("Renault or Dacia", "1.9 bar, 20 °C", "123456", even + manchester("c0fa32563412ffff6a") + "011")
    check("Citroën, Peugeot, Fiat or Mitsubishi", "2.3 bar, 22 °C", "1A2B3C4D", even + manchester("d21a2b3c4d01a54857fb") + "011")
    check("Hyundai, Kia and others", "2.3 bar, 20 °C", "5E6F7A8B", even + manchester("205e6f7a8b01aa461069") + "011")
    check("Abarth, Fiat or Mazda", "2.3 bar, 19 °C", "AA1B2C3D", even + manchester("aa1b2c3d10a845114c") + "011")
    check("Ford", "2.3 bar, 20 °C", "11223344", even + manchester("11223344884c44c2") + "011")
    check("Toyota or Lexus", "2.0 bar, 25 °C", "F0A1B2C3", "01010101001111" + differential(bits("f0a1b2c3c920806d6e"), '1') + "101")
    check("BMW or Mini", "2.3 bar, 29 °C", "1C50F175", twos + differential(bits("1c50f1758545f802037342") + "1", '1') + "11")
    check("BMW or Mini", "2.5 bar, 20 °C", "7834A97E", twos + differential(bits("7834a97e903c80516a6e") + "0", '1') + "00")
    check("Porsche", "1.5 bar, 19 °C", "23D7AD23", twos + differential(bits("23d7ad23623bbb02f05f"), '1') + "11000")
    check("Honda or Hyundai", "2.2 bar, 20 °C", "12345678", "0101010101" + "0111000101010101" + written(bits("a04612345678c1b6"), "10", "01") + "000", 49)
    check("BMW, Audi and others", "1.8 bar, 10 °C", "23E136A1", quick + manchester("0323e136a14a3e016b686b") + "00", 25)
    check("Audi", "1.3 bar, 24 °C", "20C07457", quick + manchester("0020c07457364c23") + "00", 25)
  }

  @Test
  fun readsTheWeather() {
    fun check(kind: String, where: String, steps: String, micros: Int, isSwitching: Boolean = false) {
      val found = heard(steps, micros, isSwitching)
      assertEquals(listOf(kind, where), listOf(found.name, found.where))
    }
    val start = "10".repeat(12) + bits("2dd4")
    check("Weather station", "11.8 °C, 78%", start + bits("24bf0ae2064e0802004a00010000008f07") + "001", 58)
    check("Weather station", "20.1 °C, 56%", start + bits("800a003b0000888a5938186d1c00ffffd8df") + "000", 58)
    check("Weather station", "21.0 °C, 57%", start + bits("9000342b0077a4826239003e00003fff2000ba0000260200ff9ff8000082924f") + "000", 58)
    check("Thermometer", "6.9 °C, 92%", start + bits("30c381d55c2acf0835442c") + "000", 56)
    check("Thermometer", "4.8 °C", start + bits("9284486aec") + "0", 58)
    check("Thermometer", "4.8 °C, 55%", start + bits("92844837de") + "0", 104)
    check("Weather station", "16.1 °C, 51%", start + bits("ee937ff7bffbef9efeaebfffff116c8008400410610151400000"), 124)
    check("Weather station", "3.0 °C, 95%", start + bits("cc93188002c318ffffff3368030495fff0673f"), 124)
    check("Weather station", "21.7 °C, 62%", start + bits("9a59b4a5a3da10aaaaaaaaaaaaaa8bdac8afea28a8caaaaaaa000000"), 124)
    check("Thermometer", "21.5 °C, 55%", "110" + "111000".repeat(4) + written(bits("5a3710d70a"), "100", "110") + "000", 288, true)
    check("Thermometer", "21.5 °C, 55%", written("010110101001000011010111111100110111", "100", "10000") + "1" + "0".repeat(8), 500, true)
    check("Thermometer", "-7.2 °C, 55%", written("100101011010100111111011100000110111", "10000", "100000000") + "1" + "0".repeat(18), 500, true)
    check("Thermometer", "18.6 °C, 58%", written("100100001000000010111010101000111010", "10", "1000") + "1" + "0".repeat(8), 512, true)
  }

  @Test
  fun readsRemotesAndAlarmSensors() {
    fun check(kind: String, where: String, steps: String, micros: Int) {
      val found = heard(steps, micros, true)
      assertEquals(listOf(kind, where), listOf(found.name, found.where))
    }
    val rolling = "10100111000101101001110001011010" + "0010001111001101010001011000" + "010001"
    check("Fixed-code remote", "Fixed code A3C53", written("1010001111000101001101000", "1000", "1110") + "0".repeat(31), 350)
    check("Gate remote", "Fixed code B38", "1" + written("101100111000", "011", "001") + "0".repeat(36), 320)
    check("Hörmann gate remote", "Fixed code CA694D53", "1".repeat(16) + "0" + written(bits("ca694d53"), "110", "100") + "000", 333)
    check("Rolling-code remote", "Rolling code, remote 1A2B3C4", "10".repeat(11) + "1" + "0".repeat(10) + written(rolling, "110", "100") + "0".repeat(39), 400)
    check("KlikAanKlikUit remote", "Fixed code 2CE3C2A", "1" + "0".repeat(10) + written("10110011100011110000101010010010", "10100000", "10000010") + "1" + "0".repeat(36), 275)
    check("Visonic alarm sensor", "Sensor 6F4770, triggered", written("1" + bits("6f4770cc") + "1101", "110", "100") + "0".repeat(8), 400)
    check("Risco alarm sensor", "Sensor 0174FE, quiet", "01".repeat(17) + "1010" + differential(bits("ff6001e19cb60174fe280c60600050be"), '0'), 175)
  }

  @Test
  fun tellsTheRestByTheirShape() {
    val random = randomBits(300, 8).joinToString("")
    val switching = heard(written(random.take(30), "1000", "1110") + "0".repeat(300), 400, true)
    assertEquals(listOf("Remote or sensor", "433.92 MHz", "400 µs", "3 in a row"),
      listOf(switching.name, switching.where, switching.facts["Shortest pulse"], switching.facts["Bursts"]))
    val shifting = heard(random, 100, false)
    assertEquals(listOf("Sensor", "433.92 MHz", "100 µs"), listOf(shifting.name, shifting.where, shifting.facts["Shortest pulse"]))
  }
}
