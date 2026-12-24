package nl.valdetect

import java.util.Locale
import kotlin.math.roundToInt

// What Bluetooth Low Energy devices broadcast about themselves. Nothing here connects to them.

const val TRACKERS = "Trackers"
const val GADGETS = "Glasses and Flippers"
const val DRONES = "Drones"
const val AUDIO = "Audio"
const val COMPUTERS = "Phones and computers"
const val BEACONS = "Beacons"
const val OTHERS = "Other"
val BLUETOOTH_GROUPS = listOf(TRACKERS, GADGETS, DRONES, AUDIO, COMPUTERS, BEACONS, OTHERS)

const val PARTS_KEPT = 50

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

val SERVICES = mapOf(0x180d to "Heart rate", 0x180f to "Battery level", 0x1812 to "Keyboard, mouse or remote", 0x1814 to "Running sensor",
  0x1816 to "Cycling sensor", 0x1818 to "Power meter", 0x181a to "Environment sensor", 0x1826 to "Fitness machine",
  0xfe59 to "Firmware updates")

const val SAMSUNG_TAG = 0xfd5a
const val SAMSUNG_OFFLINE = 0xfd69
const val ANY_TRACKER = 0xfcb2  // The format Apple and Google agreed on, so phones can warn about every brand
const val EDDYSTONE = 0xfeaa    // Google's beacons, and later its Find Hub trackers
const val FAST_PAIR = 0xfe2c
const val REMOTE_ID = 0xfffa
val FLIPPER_COLOURS = mapOf(0x3080 to "Unknown", 0x3081 to "Black", 0x3082 to "White", 0x3083 to "Transparent")
val ANDROID = listOf(0xfef3, 0xfcf1)
val NETWORKS = listOf("Unknown", "Apple Find My", "Google Find Hub", "Samsung", "Amazon")
val TRACKER_BRANDS = mapOf(0xfeed to "Tile", 0xfe33 to "Chipolo", 0xfa25 to "Pebblebee")

val BATTERY_WORDS = listOf("Full", "Medium", "Low", "Critical")

val AIRPODS = mapOf("0220" to "AirPods", "0F20" to "AirPods 2", "1320" to "AirPods 3", "1920" to "AirPods 4",
  "1B20" to "AirPods 4 ANC", "0E20" to "AirPods Pro", "1420" to "AirPods Pro 2", "2420" to "AirPods Pro 2",
  "2720" to "AirPods Pro 3", "0A20" to "AirPods Max", "1F20" to "AirPods Max", "0320" to "Powerbeats3",
  "0520" to "BeatsX", "0620" to "Beats Solo3", "0920" to "Beats Studio3", "1020" to "Beats Flex")
val ONE_BATTERY = setOf("AirPods Max", "Powerbeats3", "BeatsX", "Beats Solo3", "Beats Studio3", "Beats Flex")

val APPLE_ACTIVITY = mapOf(3 to "Idle", 5 to "Audio, screen off", 7 to "Screen on", 9 to "Video",
  10 to "On wrist, unlocked", 11 to "Recently used", 13 to "Driving", 14 to "On a call")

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

val AFFECTED = mapOf("WhisperPair" to "Vulnerable unless patched")

val LINK_STARTS = listOf("http://www.", "https://www.", "http://", "https://")
val LINK_ENDS = listOf(".com", ".org", ".edu", ".net", ".info", ".biz", ".gov")

// All that one address sent: chains of parts, each a length, a type and its contents.
class Advert {
  var name = ""
    private set
  val makers = Recent<Int, List<Int>>(PARTS_KEPT)
  val services = Recent<Int, List<Int>>(PARTS_KEPT)  // Every service it names, with what it says for it
  val apple = Recent<Int, List<Int>>(PARTS_KEPT)     // Apple packs several messages of its own into one

  fun add(message: ByteArray) = also {
    eachPart(message.map { it.toInt() and 0xff }, { 1 + it[0] }) { part -> if (part.size > 1) read(part[1], part.drop(2)) }
  }

  private fun read(type: Int, part: List<Int>) {
    if (type == 0x08 || type == 0x09) name = textFrom(part)
    if (type == 0x02 || type == 0x03) for (pair in part.chunked(2)) if (pair.size == 2) services.putIfAbsent(little(pair), emptyList())
    if (part.size < 2) return
    if (type == 0x16) services[little(part.take(2))] = part.drop(2)
    if (type != 0xff) return
    makers[little(part.take(2))] = part.drop(2)
    if (little(part.take(2)) == APPLE) eachPart(part.drop(2), { 2 + it[1] }) { apple[it[0]] = it.drop(2) }
  }
}

// Walks through a chain of parts that each start with how long they are.
private fun eachPart(chain: List<Int>, lengthOf: (List<Int>) -> Int, read: (List<Int>) -> Unit) {
  var rest = chain
  while (rest.size > 1 && lengthOf(rest) <= rest.size) {
    read(rest.take(lengthOf(rest)))
    rest = rest.drop(lengthOf(rest))
  }
}

private fun textFrom(bytes: List<Int>) = ByteArray(bytes.size) { bytes[it].toByte() }.decodeToString().substringBefore('\u0000')

private fun little(bytes: List<Int>) = bytes.foldRight(0) { byte, sum -> (sum shl 8) + byte }

private fun big(bytes: List<Int>) = bytes.fold(0) { sum, byte -> (sum shl 8) + byte }

class Identity(val group: String, val name: String, val facts: Map<String, String?> = emptyMap())

fun identify(advert: Advert): Identity {
  val maker = makerOf(advert)
  val found = droneFrom(advert) ?: trackerFrom(advert) ?: gadgetFrom(advert) ?: audioFrom(advert) ?: beaconFrom(advert)
    ?: computerFrom(advert) ?: Identity(OTHERS, if (maker == null) "Unknown device" else "$maker device")
  val services = advert.services.keys.mapNotNull { SERVICES[it] }.sorted().joinToString()
  return Identity(found.group, found.name, found.facts + mapOf("Maker" to maker, "Services" to services))
}

private fun makerOf(advert: Advert) = advert.makers.keys.firstNotNullOfOrNull { BLUETOOTH_MAKERS[it] }

private fun trackerFrom(advert: Advert): Identity? {
  advert.apple[0x12]?.let { return appleTracker(it) }
  advert.services[SAMSUNG_TAG]?.let { return samsungTracker(it) }
  val shared = advert.services[ANY_TRACKER].orEmpty()
  if (shared.size > 1) return tracker(NETWORKS.getOrElse(shared[0]) { "Unknown" } + " tracker", isAway = shared[1] and 1 == 0)
  val google = advert.services[EDDYSTONE]?.firstOrNull()
  if (google == 0x40 || google == 0x41) return tracker("Google Find Hub tracker", isAway = google == 0x41)
  return TRACKER_BRANDS.entries.find { it.key in advert.services }?.let { Identity(TRACKERS, "${it.value} tracker") }
}

private fun tracker(name: String, isAway: Boolean, battery: String? = null): Identity {
  return Identity(TRACKERS, name, mapOf("Owner" to if (isAway) "Away" else "Nearby", "Battery" to battery))
}

private fun appleTracker(part: List<Int>): Identity? {
  val state = part.firstOrNull() ?: return null
  val name = when (state shr 4 and 3) { 1 -> "AirTag"; 2 -> "Find My tracker"; else -> return null }
  return tracker(name, isAway = part.size == 25, BATTERY_WORDS[state shr 6])  // The long form is for strangers' phones to pass on
}

private fun samsungTracker(data: List<Int>): Identity {
  if (data.size < 13) return Identity(TRACKERS, "Samsung SmartTag")
  return tracker("Samsung SmartTag", isAway = data[0] and 7 in 1..3, BATTERY_WORDS[3 - (data[12] and 3)])
}

private fun gadgetFrom(advert: Advert): Identity? {
  val colour = FLIPPER_COLOURS.entries.find { it.key in advert.services }
  if (colour != null) return Identity(GADGETS, "Flipper Zero", mapOf("Watch out" to "Can copy badges", "Colour" to colour.value))
  return advert.makers.keys.firstNotNullOfOrNull { GLASSES[it] }?.let { Identity(GADGETS, it, mapOf("Watch out" to "Can film")) }
}

private fun audioFrom(advert: Advert): Identity? {
  advert.apple[0x07]?.let { return airPods(it) }
  val lost = advert.apple[0x12].orEmpty()
  if (lost.size == 25 && lost[0] shr 4 and 3 == 3) return Identity(AUDIO, "AirPods, separated")
  val name = advert.name.removePrefix("LE_")
  val listed = WHISPERPAIR.keys.find { it.equals(name, ignoreCase = true) || it == "Sony $name" }
  advert.services[FAST_PAIR]?.let { return fastPairAudio(it, listed) }
  if (listed != null) return Identity(AUDIO, listed, AFFECTED)
  return makerOf(advert)?.takeIf { it in AUDIO_MAKERS }?.let { Identity(AUDIO, "$it headphones or speaker") }
}

private fun airPods(part: List<Int>): Identity {
  if (part.size < 6 || part[0] != 1) return Identity(AUDIO, "AirPods or Beats")
  val name = AIRPODS[hex(part.subList(1, 3))] ?: "AirPods or Beats"
  val charging = part[5] shr 4
  val one = charge(10 * (part[4] and 15), charging and 1 != 0)
  val other = charge(10 * (part[4] shr 4), charging and 2 != 0)
  if (name in ONE_BATTERY) return Identity(AUDIO, name, mapOf("Battery" to one))
  val isLeftFirst = part[3] and 0x20 != 0
  return Identity(AUDIO, name, mapOf(
    "Left battery" to if (isLeftFirst) one else other,
    "Right battery" to if (isLeftFirst) other else one,
    "Case battery" to charge(10 * (part[5] and 15), charging and 4 != 0)))
}

private fun charge(percent: Int, isCharging: Boolean): String? {
  if (percent > 100) return null
  return if (isCharging) "$percent%, charging" else "$percent%"
}

// Three bytes are the model, sent only while pairing. Otherwise it is a list of short fields, some with batteries.
private fun fastPairAudio(data: List<Int>, listed: String?): Identity {
  val number = hex(data)
  val model = WHISPERPAIR.entries.find { number in it.value }?.key ?: listed
  val facts = if (model == null) HashMap<String, String?>() else HashMap(AFFECTED)
  facts["Pairing mode"] = if (data.size == 3) "On" else "Off"
  if (data.size == 3) facts["Model ID"] = number
  if (data.size > 3) eachPart(data.drop(1), { 1 + (it[0] shr 4) }) { field ->
    if (field[0] and 15 !in 3..4) return@eachPart
    for ((label, value) in listOf("Left", "Right", "Case").zip(field.drop(1))) facts["$label battery"] = charge(value and 127, value > 127)
  }
  return Identity(AUDIO, model ?: "Fast Pair accessory", facts)
}

private fun beaconFrom(advert: Advert): Identity? {
  val apple = advert.apple[0x02].orEmpty()
  if (apple.size == 21) {
    val id = hex(apple.take(16)).lowercase()
    return Identity(BEACONS, "iBeacon", mapOf(
      "UUID" to listOf(0..7, 8..11, 12..15, 16..19, 20..31).joinToString("-") { id.substring(it) },
      "Major, minor" to "${big(apple.subList(16, 18))}, ${big(apple.subList(18, 20))}"))
  }
  val data = advert.services[EDDYSTONE] ?: return null
  if (data.size > 3 && data[0] == 0x10) return Identity(BEACONS, "Eddystone beacon", mapOf("URL" to linkFrom(data)))
  if (data.size != 14 || data[0] != 0x20 || data[1] != 0) return Identity(BEACONS, "Eddystone beacon")
  val battery = big(data.subList(2, 4))
  val hours = big(data.subList(10, 14)) / 36_000  // It counts tenths of a second
  return Identity(BEACONS, "Eddystone beacon", mapOf(
    "Battery" to if (battery > 0) "$battery mV" else null,
    "Temperature" to if (data[4] != 0x80) "${data[4].toByte()} °C" else null,
    "Uptime" to "${hours / 24} d ${hours % 24} h"))
}

private fun linkFrom(data: List<Int>): String {
  return LINK_STARTS.getOrElse(data[2]) { "" } + data.drop(3).joinToString("") {
    if (it < 14) LINK_ENDS[it % 7] + (if (it < 7) "/" else "") else it.toChar().toString()
  }
}

private fun computerFrom(advert: Advert): Identity? {
  if (0x06 in advert.apple) return Identity(OTHERS, "HomeKit accessory")
  if (APPLE in advert.makers) return appleComputer(advert.apple)
  val windows = advert.makers[MICROSOFT].orEmpty()
  if (windows.size > 2 && windows[0] == 1) return Identity(COMPUTERS, WINDOWS_KINDS[windows[1] and 31] ?: "Windows device",
    mapOf("Nearby sharing" to if (windows[2] and 1 == 1) "Everyone" else "Own devices"))
  if (SAMSUNG_OFFLINE in advert.services) return Identity(COMPUTERS, "Samsung Galaxy, offline")
  return if (ANDROID.any { it in advert.services }) Identity(COMPUTERS, "Android device") else null
}

private fun appleComputer(parts: Map<Int, List<Int>>): Identity {
  val state = parts[0x10]?.takeIf { it.size > 1 }
  val hotspot = parts[0x0e]?.takeIf { it.size > 5 }
  val name = when {
    0x0b in parts || state != null && state[0] and 15 == 10 -> "Apple Watch"
    hotspot != null -> "iPhone or iPad, hotspot on"
    0x09 in parts -> "Apple TV or Mac, AirPlay on"
    else -> "Apple device"
  }
  return Identity(COMPUTERS, name, mapOf(
    "Activity" to state?.let { APPLE_ACTIVITY[it[0] and 15] },
    "Wi-Fi" to state?.let { if (it[1] and 4 != 0) "On" else "Off" },
    "Battery" to hotspot?.let { "${it[2]}%" },
    "Mobile signal" to hotspot?.let { "${it[5]}/4 bars" }))
}

// Drones in Europe have to broadcast who and where they are, and where their pilot stands (ASTM F3411).
private fun droneFrom(advert: Advert): Identity? {
  val data = advert.services[REMOTE_ID] ?: return null
  if (data.size < 27 || data[0] != 0x0d) return null
  val messages = if (data[2] shr 4 == 15) data.drop(5).chunked(25) else listOf(data.subList(2, 27))
  return Identity(DRONES, "Drone", messages.filter { it.size == 25 }.map { droneFacts(it) }.fold(emptyMap()) { all, facts -> all + facts })
}

private fun droneFacts(part: List<Int>): Map<String, String?> {
  val text = textFrom(part.subList(2, 22))
  val speed = if (part[1] and 1 == 1) part[3] * 0.75 + 63.75 else part[3] * 0.25  // In metres a second
  val height = little(part.subList(17, 19))
  return when (part[0] shr 4) {
    0 -> if (part[1] shr 4 in 1..2) mapOf("Serial number" to text) else emptyMap()
    1 -> mapOf(
      "Position" to placeFrom(part.drop(5)),
      "Speed" to if (part[3] < 255) "${(3.6 * speed).roundToInt()} km/h" else null,
      "Height" to if (height > 0) "${height / 2 - 1000} m" else null)
    4 -> mapOf("Pilot position" to placeFrom(part.drop(2)))
    5 -> mapOf("Operator ID" to text)
    else -> emptyMap()
  }
}

private fun placeFrom(part: List<Int>): String? {
  val north = little(part.subList(0, 4))
  val east = little(part.subList(4, 8))
  return if (north == 0 && east == 0) null else "%.5f, %.5f".format(Locale.ROOT, north / 1e7, east / 1e7)
}
