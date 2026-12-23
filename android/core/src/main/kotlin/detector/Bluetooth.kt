package detector

import java.util.Locale

// What Bluetooth Low Energy devices broadcast about themselves. Nothing here connects to them.

const val TRACKERS = "Trackers"
const val GADGETS = "Smart glasses and Flippers"
const val DRONES = "Drones"
const val AUDIO = "Headphones and speakers"
const val COMPUTERS = "Phones and computers"
const val BEACONS = "Beacons"
const val OTHERS = "Everything else"
val BLUETOOTH_GROUPS = listOf(TRACKERS, GADGETS, DRONES, AUDIO, COMPUTERS, BEACONS, OTHERS)

const val MICROSOFT = 0x0006
const val APPLE = 0x004c

val BLUETOOTH_MAKERS = mapOf(
  MICROSOFT to "Microsoft", APPLE to "Apple", 0x0057 to "Harman", 0x0065 to "HP", 0x006b to "Polar", 0x0075 to "Samsung",
  0x0087 to "Garmin", 0x009e to "Bose", 0x009f to "Suunto", 0x00c4 to "LG", 0x00cc to "Beats", 0x00e0 to "Google",
  0x0103 to "Bang & Olufsen", 0x011f to "Volkswagen", 0x012d to "Sony", 0x0157 to "Amazfit", 0x0171 to "Amazon",
  0x018e to "Google", 0x01ab to "Meta", 0x01da to "Logitech", 0x01dd to "Philips", 0x022b to "Tesla", 0x027d to "Huawei",
  0x02b2 to "Oura", 0x02c5 to "Lenovo", 0x038f to "Xiaomi", 0x03c2 to "Snap", 0x041e to "Dell", 0x0494 to "Sennheiser",
  0x0499 to "Ruuvi", 0x0553 to "Nintendo", 0x055d to "Valve", 0x058e to "Meta", 0x05a7 to "Sonos", 0x060f to "Philips Hue",
  0x065a to "Marshall", 0x067c to "Tile", 0x072f to "OnePlus", 0x075a to "Harman", 0x079a to "Oppo", 0x07d0 to "Tuya",
  0x0837 to "Vivo", 0x08aa to "DJI", 0x08c3 to "Chipolo", 0x0cc2 to "Anker", 0x0ccb to "Nothing", 0x0d53 to "Luxottica",
  0x0e29 to "Flipper Devices")
val AUDIO_MAKERS = setOf("Harman", "Bose", "Beats", "Bang & Olufsen", "Sennheiser", "Sonos", "Marshall")
val GLASSES = mapOf(0x0d53 to "Ray-Ban or Oakley smart glasses", 0x01ab to "Meta glasses or headset",
  0x058e to "Meta glasses or headset", 0x03c2 to "Snap Spectacles")

val OFFERS = mapOf(0x180d to "Heart rate", 0x180f to "Battery level", 0x1812 to "Keyboard, mouse or remote", 0x1814 to "Running",
  0x1816 to "Cycling", 0x1818 to "Cycling power", 0x181a to "Air quality and weather", 0x1826 to "Gym machine",
  0xfe59 to "Firmware updates")

const val SAMSUNG_TAG = 0xfd5a
const val SAMSUNG_OFFLINE = 0xfd69
const val ANY_TRACKER = 0xfcb2  // The format Apple and Google agreed on, so phones can warn about every brand
const val EDDYSTONE = 0xfeaa    // Google's beacons, and later its Find Hub trackers
const val FAST_PAIR = 0xfe2c
const val REMOTE_ID = 0xfffa
const val FLIPPER = 0x3080      // Plus the colour of its case
val ANDROID = listOf(0xfef3, 0xfcf1)
val NETWORKS = listOf("Unknown", "Apple Find My", "Google Find Hub", "Samsung", "Amazon")
val TRACKER_BRANDS = mapOf(0xfeed to "Tile", 0xfe33 to "Chipolo", 0xfa25 to "Pebblebee")

val BATTERY_WORDS = listOf("Full", "Medium", "Low", "Almost empty")

val AIRPODS = mapOf("0220" to "AirPods", "0F20" to "AirPods 2", "1320" to "AirPods 3", "1920" to "AirPods 4",
  "1B20" to "AirPods 4 ANC", "0E20" to "AirPods Pro", "1420" to "AirPods Pro 2", "2420" to "AirPods Pro 2",
  "2720" to "AirPods Pro 3", "0A20" to "AirPods Max", "1F20" to "AirPods Max", "0320" to "Powerbeats3",
  "0520" to "BeatsX", "0620" to "Beats Solo3", "0920" to "Beats Studio3", "1020" to "Beats Flex")
val ONE_BATTERY = setOf("AirPods Max", "Powerbeats3", "BeatsX", "Beats Solo3", "Beats Studio3", "Beats Flex")

val APPLE_ACTIVITY = mapOf(3 to "Idle", 5 to "Playing audio, screen off", 7 to "Screen on", 9 to "Watching video",
  10 to "On a wrist, unlocked", 11 to "Just used", 13 to "Driving", 14 to "In a call")

val WINDOWS_KINDS = mapOf(1 to "Xbox", 6 to "iPhone", 7 to "iPad", 8 to "Android device", 9 to "Windows desktop",
  11 to "Windows phone", 12 to "Linux device", 13 to "Windows IoT device", 14 to "Surface Hub", 15 to "Windows laptop",
  16 to "Windows tablet")

// Models listed at whisperpair.eu/vulnerable-devices, with their Fast Pair numbers from github.com/KULeuven-COSIC/WhisperPair.
val WHISPERPAIR = mapOf(
  "Sony WH-1000XM6" to "033E0A 0CA28F 1FB180 2AB3EF 3DD340 610D7B 62F690 70347B 98CFD8 CC2859 D87C41 DDCAE5",
  "Sony WH-1000XM5" to "12C287 36153A 5C7CDC 6E1D0A 6F40BE 803861 9CB5F3 AAD97E C4837A D446A7 D8F3BA ED2964",
  "Sony WH-1000XM4" to "01EEB4 058D08 3E8690 47BF60 5ED8A0 635B86 6E0A3E 8F0679 BA2B3D CC438E F1E726 F3622C",
  "Sony WF-1000XM5" to "14471F 47ECDB 5F6FCD 676036 8A8F23 9AE05C BEBAAA E5B4B0 F823ED",
  "Sony WH-CH720N" to "118B3C 12532D 44E662 5C4833 7FE8B2 8ADC1B CC76E0 F42FFC",
  "Pixel Buds Pro 2" to "02FC97 05D40E 2EE57B C193F7 C55C79 DA2DB1 FB19ED",
  "OnePlus Nord Buds 3 Pro" to "402292 CC6408",
  "Nothing Ear (a)" to "03464E 404D6D 441312 5E3FBC 839E9A 8B6380 C34F3B",
  "JBL TUNE BEAM" to "32408B 3BDEC0 646DC8 A8E353 C1CFF6 E09172",
  "Redmi Buds 5 Pro" to "568B56 5E755B AA3674",
  "MOTIF II A.N.C." to "091827 D8058C EC1974",
  "soundcore Liberty 4 NC" to "06D8FC 528C42 CE9C29 D1E4E3 E9BB8F",
  "Jabra Elite 8 Active" to "1A6A2A 39A8BA 3DE13B AE8DCA").mapValues { it.value.split(" ") }

val LINK_STARTS = listOf("http://www.", "https://www.", "http://", "https://")
val LINK_ENDS = listOf(".com", ".org", ".edu", ".net", ".info", ".biz", ".gov")

// One message: a chain of parts, each a length, a type and its contents.
class Advert(bytes: ByteArray) {
  var name = ""
  val makers = LinkedHashMap<Int, IntArray>()
  val services = LinkedHashMap<Int, IntArray>()  // Every service it names, with what it says for it

  init {
    var start = 0
    while (start + 1 < bytes.size && bytes[start] != 0.toByte()) {
      val end = start + 1 + (bytes[start].toInt() and 0xff)
      if (end <= bytes.size) read(bytes[start + 1].toInt() and 0xff, bytes.copyOfRange(start + 2, end))
      start = end
    }
  }

  private fun read(type: Int, bytes: ByteArray) {
    val part = IntArray(bytes.size) { bytes[it].toInt() and 0xff }
    if (type == 0x08 || type == 0x09) name = bytes.decodeToString().filter { !it.isISOControl() }.trim()
    if (type == 0x02 || type == 0x03) {
      for (n in 0 until part.size / 2) services.putIfAbsent(little(part, 2 * n, 2), intArrayOf())
    }
    if (part.size < 2) return
    if (type == 0x16) services[little(part, 0, 2)] = part.copyOfRange(2, part.size)
    if (type == 0xff) makers[little(part, 0, 2)] = part.copyOfRange(2, part.size)
  }
}

class Identity(val group: String, val name: String) {
  val facts = LinkedHashMap<String, String>()
}

fun identify(advert: Advert): Identity {
  val maker = makerOf(advert)
  val found = droneFrom(advert) ?: trackerFrom(advert) ?: gadgetFrom(advert) ?: audioFrom(advert) ?: beaconFrom(advert) ?:
    computerFrom(advert) ?: Identity(OTHERS, if (maker == null) "Unknown device" else "$maker device")
  if (maker != null) found.facts["Maker"] = maker
  val offers = advert.services.keys.mapNotNull { OFFERS[it] }
  if (offers.isNotEmpty()) found.facts["Offers"] = offers.joinToString()
  return found
}

fun makerOf(advert: Advert): String? {
  return advert.makers.keys.firstNotNullOfOrNull { BLUETOOTH_MAKERS[it] }
}

// Apple packs several messages into one, each a type, a length and its contents.
fun appleParts(advert: Advert): Map<Int, IntArray> {
  val data = advert.makers[APPLE] ?: return emptyMap()
  val parts = LinkedHashMap<Int, IntArray>()
  var start = 0
  while (start + 1 < data.size) {
    val end = start + 2 + data[start + 1]
    if (end > data.size) return parts
    parts[data[start]] = data.copyOfRange(start + 2, end)
    start = end
  }
  return parts
}

private fun trackerFrom(advert: Advert): Identity? {
  appleParts(advert)[0x12]?.let { return appleTracker(it) }
  advert.services[SAMSUNG_TAG]?.let { return samsungTracker(it) }

  val shared = advert.services[ANY_TRACKER]
  if (shared != null && shared.size > 1) {
    return tracker(NETWORKS.getOrElse(shared[0]) { "Unknown" } + " tracker", away = shared[1] and 1 == 0)
  }

  val google = advert.services[EDDYSTONE]?.firstOrNull()
  if (google == 0x40 || google == 0x41) return tracker("Google Find Hub tracker", away = google == 0x41)
  val brand = TRACKER_BRANDS.entries.find { it.key in advert.services } ?: return null
  return Identity(TRACKERS, "${brand.value} tracker")
}

private fun tracker(name: String, away: Boolean): Identity {
  val found = Identity(TRACKERS, name)
  found.facts["Owner"] = if (away) "Away" else "Nearby"
  return found
}

private fun appleTracker(part: IntArray): Identity? {
  if (part.isEmpty()) return null
  val name = when (part[0] shr 4 and 3) { 1 -> "AirTag"; 2 -> "Find My tracker"; else -> return null }
  val found = tracker(name, away = part.size == 25)  // The long form is for strangers' phones to pass on
  found.facts["Battery"] = BATTERY_WORDS[part[0] shr 6]
  return found
}

private fun samsungTracker(data: IntArray): Identity {
  if (data.size < 13) return Identity(TRACKERS, "Samsung SmartTag")
  val found = tracker("Samsung SmartTag", away = data[0] and 7 in 1..3)
  found.facts["Battery"] = BATTERY_WORDS[3 - (data[12] and 3)]
  return found
}

private fun gadgetFrom(advert: Advert): Identity? {
  val color = listOf("Unknown", "Black", "White", "Transparent").withIndex().find { FLIPPER + it.index in advert.services }
  if (color != null) {
    val found = Identity(GADGETS, "Flipper Zero")
    found.facts["Colour"] = color.value
    return found
  }
  val glasses = advert.makers.keys.firstNotNullOfOrNull { GLASSES[it] } ?: return null
  return Identity(GADGETS, glasses)
}

private fun audioFrom(advert: Advert): Identity? {
  val apple = appleParts(advert)
  apple[0x07]?.let { return airPods(it) }
  if (apple[0x12]?.size == 25 && apple[0x12]!![0] shr 4 and 3 == 3) return Identity(AUDIO, "AirPods, away from their owner")

  val fastPair = advert.services[FAST_PAIR]
  val name = advert.name.removePrefix("LE_")
  val listed = WHISPERPAIR.keys.find { it.equals(name, ignoreCase = true) || it == "Sony $name" }
  if (fastPair != null) return fastPairAudio(fastPair, listed)
  if (listed != null) return affected(Identity(AUDIO, listed))
  val maker = makerOf(advert)?.takeIf { it in AUDIO_MAKERS } ?: return null
  return Identity(AUDIO, "$maker headphones or speaker")
}

private fun affected(found: Identity): Identity {
  found.facts["WhisperPair"] = "Known affected model, unless updated"
  return found
}

private fun airPods(part: IntArray): Identity {
  if (part.size < 6 || part[0] != 1) return Identity(AUDIO, "AirPods or Beats")
  val name = AIRPODS["%02X%02X".format(part[1], part[2])] ?: "AirPods or Beats"
  val found = Identity(AUDIO, name)
  val charging = part[5] shr 4
  val pods = listOf(part[4] and 15, part[4] shr 4).withIndex().map { charge(10 * it.value, charging shr it.index and 1 == 1) }
  if (name in ONE_BATTERY) {
    pods[0]?.let { found.facts["Battery"] = it }
    return found
  }
  val leftFirst = part[3] and 0x20 != 0
  val levels = listOf("Left" to pods[if (leftFirst) 0 else 1], "Right" to pods[if (leftFirst) 1 else 0],
    "Case" to charge(10 * (part[5] and 15), charging and 4 != 0))
  for ((label, level) in levels) if (level != null) found.facts["$label battery"] = level
  return found
}

private fun charge(percent: Int, charging: Boolean): String? {
  if (percent > 100) return null
  return if (charging) "$percent%, charging" else "$percent%"
}

// Three bytes are the model, sent only while pairing. Otherwise it is a list of short fields, some with batteries.
private fun fastPairAudio(data: IntArray, listed: String?): Identity {
  val number = data.joinToString("") { "%02X".format(it) }
  val model = WHISPERPAIR.entries.find { number in it.value }?.key ?: listed
  val found = Identity(AUDIO, model ?: "Fast Pair accessory")
  if (model != null) affected(found)
  found.facts["Pairing mode"] = if (data.size == 3) "On" else "Off"
  if (data.size == 3) {
    found.facts["Model number"] = number
    return found
  }
  var start = 1
  while (start < data.size) {
    val end = start + 1 + (data[start] shr 4)
    if (data[start] and 15 in 3..4 && end <= data.size) {
      for ((label, value) in listOf("Left", "Right", "Case").zip(data.slice(start + 1 until end))) {
        charge(value and 127, value > 127)?.let { found.facts["$label battery"] = it }
      }
    }
    start = end
  }
  return found
}

private fun beaconFrom(advert: Advert): Identity? {
  val apple = appleParts(advert)[0x02]
  if (apple != null && apple.size == 21) {
    val found = Identity(BEACONS, "iBeacon")
    val id = apple.take(16).joinToString("") { "%02x".format(it) }
    found.facts["Beacon ID"] = listOf(0..7, 8..11, 12..15, 16..19, 20..31).joinToString("-") { id.substring(it) }
    found.facts["Major and minor"] = "${big(apple, 16, 2)}, ${big(apple, 18, 2)}"
    return found
  }
  val data = advert.services[EDDYSTONE] ?: return null
  val found = Identity(BEACONS, "Eddystone beacon")
  if (data.size > 3 && data[0] == 0x10) found.facts["Link"] = linkFrom(data)
  if (data.size == 14 && data[0] == 0x20 && data[1] == 0) {
    if (big(data, 2, 2) > 0) found.facts["Battery"] = "${big(data, 2, 2)} mV"
    if (data[4] != 0x80) found.facts["Temperature"] = "${data[4].toByte()} °C"
    found.facts["Running for"] = "${big(data, 10, 4) / 864_000} days"
  }
  return found
}

private fun linkFrom(data: IntArray): String {
  val rest = data.drop(3).joinToString("") {
    when (it) {
      in 0..6 -> LINK_ENDS[it] + "/"
      in 7..13 -> LINK_ENDS[it - 7]
      else -> it.toChar().toString()
    }
  }
  return LINK_STARTS.getOrElse(data[2]) { "" } + rest
}

private fun computerFrom(advert: Advert): Identity? {
  val apple = appleParts(advert)
  if (0x06 in apple) return Identity(OTHERS, "HomeKit accessory")
  if (APPLE in advert.makers) return appleComputer(apple)
  val windows = advert.makers[MICROSOFT]
  if (windows != null && windows.size > 2 && windows[0] == 1) {
    val found = Identity(COMPUTERS, WINDOWS_KINDS[windows[1] and 31] ?: "Windows device")
    found.facts["Nearby sharing"] = if (windows[2] and 1 == 1) "Open to everyone" else "Own devices only"
    return found
  }
  if (SAMSUNG_OFFLINE in advert.services) return Identity(COMPUTERS, "Samsung Galaxy, offline")
  if (ANDROID.any { it in advert.services }) return Identity(COMPUTERS, "Android device")
  return null
}

private fun appleComputer(parts: Map<Int, IntArray>): Identity {
  val state = parts[0x10]?.takeIf { it.size > 1 }
  val hotspot = parts[0x0e]?.takeIf { it.size > 5 }
  val name = when {
    0x0b in parts || state != null && state[0] and 15 == 10 -> "Apple Watch"
    hotspot != null -> "iPhone or iPad with a hotspot"
    0x09 in parts -> "Apple TV, or a Mac with AirPlay"
    else -> "Apple device"
  }
  val found = Identity(COMPUTERS, name)
  if (state != null) {
    APPLE_ACTIVITY[state[0] and 15]?.let { found.facts["Doing"] = it }
    found.facts["Wi-Fi"] = if (state[1] and 4 != 0) "On" else "Off"
  }
  if (hotspot != null) {
    found.facts["Battery"] = "${hotspot[2]}%"
    found.facts["Mobile signal"] = "${hotspot[5]} of 4 bars"
  }
  return found
}

// Drones in Europe have to broadcast who and where they are, and where their pilot stands (ASTM F3411).
private fun droneFrom(advert: Advert): Identity? {
  val data = advert.services[REMOTE_ID] ?: return null
  if (data.size < 27 || data[0] != 0x0d) return null
  val found = Identity(DRONES, "Drone")
  val message = data.copyOfRange(2, data.size)
  val pack = message[0] shr 4 == 15
  val messages = if (pack) message.drop(3).chunked(25) else listOf(message.take(25))
  for (part in messages) if (part.size == 25) readDrone(part.toIntArray(), found.facts)
  return found
}

private fun readDrone(part: IntArray, facts: MutableMap<String, String>) {
  val text = part.slice(2..21).takeWhile { it != 0 }.joinToString("") { it.toChar().toString() }
  when (part[0] shr 4) {
    0 -> if (part[1] shr 4 in 1..2) facts["Serial number"] = text
    1 -> {
      val fast = part[1] and 1 == 1
      placeFrom(part, 5)?.let { facts["Position"] = it }
      if (part[3] != 255) facts["Speed"] = "${Math.round((if (fast) part[3] * 0.75 + 63.75 else part[3] * 0.25) * 3.6)} km/h"
      if (little(part, 17, 2) > 0) facts["Height"] = "${little(part, 17, 2) / 2 - 1000} m"
    }
    4 -> placeFrom(part, 2)?.let { facts["Pilot position"] = it }
    5 -> facts["Operator"] = text
  }
}

private fun placeFrom(part: IntArray, start: Int): String? {
  val north = little(part, start, 4)
  val east = little(part, start + 4, 4)
  if (north == 0 && east == 0) return null
  return "%.5f, %.5f".format(Locale.ROOT, north / 1e7, east / 1e7)
}

private fun little(data: IntArray, start: Int, count: Int): Int {
  return (0 until count).sumOf { data[start + it] shl 8 * it }
}

private fun big(data: IntArray, start: Int, count: Int): Int {
  return (0 until count).fold(0) { sum, n -> (sum shl 8) + data[start + n] }
}
