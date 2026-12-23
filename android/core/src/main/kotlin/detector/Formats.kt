package detector

import java.util.Locale

// What remotes, alarm sensors, thermometers and tyre sensors send. Most of it was worked out by the people behind rtl_433.

// What one message gave away. The key tells two of the same kind apart.
class Found(val key: String, val where: String, val facts: Map<String, String?>)

class Parts(private val values: Map<String, Int>) {
  operator fun get(name: String) = values.getValue(name)
  fun find(name: String) = values[name]
}

// One kind of message. The layout is its parts in order, each a name and how many bits it has. A part of only ones and zeros is the
// same in every message. A message without a proper check sum has to be heard a few times.
class Format(val name: String, layout: String, val times: Int = 1, private val open: (IntArray) -> IntArray? = { it },
  private val meaning: (Parts) -> Found?) {
  private class Part(val name: String, val digits: String) {
    val count = if (name == "") digits.length else digits.toInt()
  }

  private val parts = layout.split(" ").map { part -> Part(part.trimEnd { it.isDigit() }, part.dropWhile { it.isLetter() }) }
  private val count = parts.sumOf { it.count }

  fun foundBy(read: (Int) -> List<IntArray>) = read(count).mapNotNull(open).mapNotNull { partsOf(it) }.mapNotNull(meaning)

  private fun partsOf(bits: IntArray): Parts? {
    val values = HashMap<String, Int>()
    var at = 0
    for (part in parts) {
      val value = numberFrom(bits, at, part.count)
      if (part.name == "" && value != part.digits.toInt(2)) return null
      values[part.name] = value
      at = at + part.count
    }
    return Parts(values)
  }
}

private fun code(number: Int, digits: Int) = "%0${digits}X".format(number)

fun signed(number: Int, count: Int) = number shl (32 - count) shr (32 - count)

private fun numberOf(parts: Parts) = parts.find("id") ?: (Integer.reverseBytes(parts["backwards"]) ushr 8)

private fun decimal(digits: Int) = digits.toString(16).toIntOrNull()  // For numbers that spend four bits on every digit

fun flipped(bits: IntArray) = IntArray(bits.size) { 1 - bits[it] }

private fun crc(polynomial: Int, width: Int = 8, first: Int = 0) = { bits: IntArray ->
  bits.takeIf { remainder(it, 0, it.size, polynomial, width, first) == 0 }
}

fun isSum(bytes: List<Int>) = bytes.dropLast(1).sum() % 256 == bytes.last()

private fun fixedCode(code: String, facts: Map<String, String?>) =
  Found(code, "Fixed code $code", mapOf("Code" to "Fixed, can be recorded and played back") + facts)

private fun rollingCode(remote: String, facts: Map<String, String?>) =
  Found(remote, "Rolling code, remote $remote", mapOf("Code" to "Rolling, different every time") + facts)

private fun alarmSensor(number: String, isTriggered: Boolean, isOpen: Boolean, battery: String?) =
  Found(number, "Sensor $number, ${if (isTriggered) "triggered" else "quiet"}", mapOf(
    "Case" to if (isOpen) "Open" else "Closed", "Battery" to battery, "Encryption" to "None"))

private fun batteryOf(parts: Parts): String? {
  val isLow = parts.find("low") ?: parts.find("full")?.let { 1 - it }
  return isLow?.let { if (it == 1) "Low" else "Good" }
}

private fun weather(parts: Parts, celsius: Double?, humidity: Int? = parts.find("wet")): Found? {
  if (celsius != null && celsius !in -40.0..70.0) return null
  val number = parts["id"].toString()
  val reading = listOfNotNull(celsius?.let { "%.1f °C".format(Locale.ROOT, it) }, humidity?.takeIf { it in 1..100 }?.let { "$it%" })
  return Found(number, reading.joinToString(), mapOf("Number" to number, "Channel" to parts.find("channel")?.let { "${it + 1}" },
    "Battery" to batteryOf(parts)))
}

private fun thermometer(layout: String, times: Int = 1, open: (IntArray) -> IntArray? = { it }) =
  Format("Thermometer", layout, times, open) { weather(it, signed(it["heat"], 12) / 10.0) }

// Sold as LaCrosse and Technoline.
private val laCrosse = Format("Thermometer", "1001 id6 x2 heat12 low1 wet7 check8", open = crc(0x31)) { parts ->
  decimal(parts["heat"])?.let { weather(parts, it / 10.0 - 40) }
}

// Sold as Ecowitt, Froggit, Misol and more.
private fun fineOffset(name: String, layout: String): Format {
  return Format(name, layout, open = { bits -> bits.takeIf { isSum(bytesOf(it)) && remainder(it, 0, it.size - 8, 0x31, 8, 0) == 0 } }) {
    weather(it, (it["heat"] - 400) / 10.0)
  }
}

private fun bresser(layout: String, open: (IntArray) -> IntArray?) = Format("Weather station", layout, open = open) { parts ->
  weather(parts, decimal(parts["heat"])?.let { (if (it > 600) it - 1000 else it) / 10.0 }, decimal(parts["wet"]))
}

// Bresser's check sum adds up a key that changes with every bit, for the bits that are set. It comes first in the message.
private fun hasDigest(bits: IntArray, first: Int, mask: Int): Boolean {
  var key = first
  var sum = mask
  for (n in 16 until bits.size) {
    if (bits[n] == 1) sum = sum xor key
    key = (key shr 1) xor if (key % 2 == 1) 0x8810 else 0
  }
  return sum == numberFrom(bits, 0, 16)
}

private fun lidl(bits: IntArray): IntArray? {
  val bytes = bytesOf(flipped(bits))
  val mixed = bitsOf(listOf(bytes.take(4).reduce(Int::xor)))
  return if (remainder(mixed, 0, 8, 0x31, 8, 0x53) == bytes[4]) bitsOf(bytes) else null
}

// Somfy mixes every byte with the one before it.
private fun somfy(bits: IntArray): IntArray? {
  val bytes = bytesOf(bits)
  val plain = bytes.indices.map { if (it == 0) bytes[0] else bytes[it] xor bytes[it - 1] }
  val sum = plain.reduce(Int::xor)
  return if (sum shr 4 == sum and 15) bitsOf(plain) else null
}

private val somfyButtons = mapOf(1 to "My", 2 to "Up", 4 to "Down", 8 to "Program")

// The pressure in kPa is what was sent times a scale plus an offset. The degrees are counted from some way below zero.
private fun tyre(cars: String, layout: String, scale: Double, offset: Double, below: Int, times: Int = 1,
  open: (IntArray) -> IntArray?): Format {
  return Format("Tyre sensor", layout, times, open) {
    val pressure = it["pressure"] * scale + offset
    val degrees = it["heat"] - below
    val number = code(numberOf(it), 6)
    if (pressure !in 100.0..900.0 || degrees !in -40..120) null
    else Found(number, "%.1f bar, %d °C".format(Locale.ROOT, pressure / 100, degrees), mapOf("Number" to number, "Fits" to cars))
  }
}

private const val WEATHER_START = "10100010110111010100"

// Every kind of message, by the way it is written. A signal is read in one way only, so the ones with the surest check sum come first.
val FORMATS: List<Pair<Writing, List<Format>>> = listOf(
  Clocked(52.0, "010101010101010101010110", Halves.MANCHESTER) to listOf(
    tyre("Renault or Dacia", "x6 pressure10 heat8 backwards24 x16 check8", 0.75, 0.0, 30, open = crc(0x07)),
    tyre("Hyundai, Kia and others", "x8 id32 x8 pressure8 heat8 x8 check8", 1.375, 0.0, 50, open = crc(0x07, first = 0xaa)),
    tyre("Citroën, Peugeot, Fiat or Mitsubishi", "x8 id32 x8 pressure8 heat8 x16", 1.364, 0.0, 50, 2) { bits ->
      bits.takeIf { bytesOf(it).drop(1).reduce(Int::xor) == 0 }
    },
    tyre("Abarth, Fiat or Mazda", "id32 x8 pressure8 heat8 x16", 1.38, 0.0, 50, 2) { bits ->
      bits.takeIf { bytesOf(it).reduce(Int::xor) == 0 }
    },
    tyre("Ford", "id32 pressure8 0 heat7 x16", 1.724, 0.0, 56, 2) { bits -> bits.takeIf { isSum(bytesOf(it)) } }),
  Clocked(52.0, "01010101001111", Halves.DIFFERENTIAL) to listOf(
    tyre("Toyota or Lexus", "id32 x1 pressure8 heat8 x15 check8", 1.724, -48.3, 40, open = crc(0x07, first = 0x80))),
  Clocked(52.0, "110011001100110011001101", Halves.DIFFERENTIAL) to listOf(
    tyre("BMW or Mini", "id32 pressure8 heat8 x24 check16", 2.5, -107.5, 40, open = crc(0x1021, 16)),
    tyre("BMW or Mini", "id32 pressure8 heat8 x16 check16", 2.5, -107.5, 40, open = crc(0x1021, 16)),
    tyre("Porsche", "id32 pressure8 heat8 x16 check16", 2.5, -100.0, 40, open = crc(0x1021, 16, 0xffff))),
  Clocked(49.0, "1000111010101010", Halves.MANCHESTER) to listOf(
    tyre("Honda or Hyundai", "pressure8 heat8 id32 x8 check8", 1.0, 60.0, 50, 2, crc(0x07))),
  Clocked(25.0, "101010101010101001011001", Halves.MANCHESTER) to listOf(
    tyre("BMW, Audi and others", "x8 id32 pressure8 heat8 x24 check8", 2.45, 0.0, 52, open = crc(0x2f, first = 0xaa)),
    tyre("Audi", "x8 id32 pressure8 heat8 check8", 2.45, 0.0, 52, open = crc(0x2f, first = 0xaa))),

  Clocked(58.0, WEATHER_START) to listOf(
    fineOffset("Weather station", "00100100 id8 x12 low1 heat11 wet8 x88"),
    fineOffset("Weather station", "10000000 id24 x30 heat10 wet8 x64"),
    fineOffset("Weather station", "10010000 id24 x30 heat10 wet8 x176"),
    fineOffset("Thermometer", "0011 x4 id8 x1 channel3 x1 low1 heat10 wet8 x16"),
    laCrosse),
  Clocked(104.4, WEATHER_START) to listOf(laCrosse),
  Clocked(124.0, WEATHER_START) to listOf(
    bresser("x16 id32 x48 heat12 x2 full1 x1 wet8 x16") { bits -> bits.takeIf { hasDigest(it, 0x5412, 0) } },
    bresser("x16 id16 x80 heat12 x4 wet8 x64") { bits ->
      IntArray(bits.size) { bits[it] xor (it + 1) % 2 }.takeIf { hasDigest(it, 0xba95, 0x6df1) }
    },
    // The second half is the first one upside down. A minus and the hundreds come after the number they belong to
    Format("Weather station", "x112 id8 x40 tens8 x4 hundreds4 wet8 x20 minus4", open = { bits ->
      bits.takeIf { (0 until 104).all { n -> it[n] != it[n + 104] } }
    }) { parts ->
      val tenths = decimal(parts["hundreds"] * 256 + parts["tens"])
      weather(parts, tenths?.let { (if (parts["minus"] == 0) it else -it) / 10.0 }, decimal(parts["wet"]))
    }),

  Clocked(604.0, "111000000001", Halves.MANCHESTER, isSwitching = true) to listOf(  // Upside down, as here a rise means 1
    Format("Somfy remote", "x8 button4 x20 backwards24", open = ::somfy) {
      rollingCode(code(numberOf(it), 6), mapOf("Button" to somfyButtons[it["button"]], "For" to "Blinds, awnings and gates"))
    }),
  Clocked(175.0, "0101010101011010", Halves.DIFFERENTIAL, isSwitching = true) to listOf(
    Format("Risco alarm sensor", "1111111101100000 x32 id24 x24 state4 x28", open = crc(0x8005, 16, 0x8181)) {
      alarmSensor(code(it["id"], 6), it["state"] in listOf(10, 12), it["state"] in listOf(6, 10), null)
    }),
  Widths() to listOf(
    thermometer("id8 wet8 low1 x1 channel2 heat12 check8", open = ::lidl),
    Format("Visonic alarm sensor", "1 id24 open1 alarm1 low1 x5 check4", open = { bits ->
      bits.takeIf { it.drop(1).chunked(4).map { part -> numberFrom(part.toIntArray(), 0, 4) }.reduce(Int::xor) == 0 }
    }) { alarmSensor(code(it["id"], 6), it["alarm"] == 1, it["open"] == 1, batteryOf(it)) },
    Format("Rolling-code remote", "x32 id28 x4 low1 x1", 2) {
      rollingCode(code(Integer.reverse(it["id"]) ushr 4, 7), mapOf("Chip" to "KeeLoq", "Battery" to batteryOf(it)))
    },
    Format("Hörmann gate remote", "code32", 2) { fixedCode(code(it["code"], 8), emptyMap()) },
    Format("Fixed-code remote", "id20 button4 0", 3, ::flipped) {
      fixedCode(code(it["id"], 5), mapOf("Button" to it["button"].toString(), "Chip" to "EV1527, PT2262 or alike",
        "Also in" to "Doorbells and cheap alarm sensors"))
    }),
  Widths(pauseFirst = true) to listOf(
    Format("Gate remote", "code12", 3) {
      fixedCode(code(it["code"], 3), mapOf("Possible codes" to "4,096", "Made by" to "CAME, Nice and others"))
    }),
  Pauses(275.0, 1_300.0, Halves.MANCHESTER) to listOf(
    Format("KlikAanKlikUit remote", "id26 all1 on1 unit4") {
      val button = (if (it["all"] == 1) "All" else "Unit ${it["unit"] + 1}") + if (it["on"] == 1) " on" else " off"
      fixedCode(code(it["id"], 7), mapOf("Button" to button, "For" to "Lights and sockets"))
    }),
  Pauses(1_000.0, 2_000.0) to listOf(
    thermometer("id8 full1 0 channel2 heat12 1111 check8") { bits ->
      bits.takeIf { remainder(it.copyOf(28) + IntArray(4) + it.copyOfRange(28, 36), 0, 40, 0x31, 8, 0x6c) == 0 }
    },
    thermometer("id8 full1 0 channel2 heat12 1111 wet8", 3)),
  Pauses(2_000.0, 4_000.0) to listOf(thermometer("1001 id8 full1 x1 channel2 heat12 wet8", 3)),
  Pauses(576.0, 1_536.0) to listOf(thermometer("id8 full1 x1 channel2 heat12 1010 wet8", 3)),
)
