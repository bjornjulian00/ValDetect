package nl.valdetect

import java.util.*
import kotlin.math.roundToInt

// What Bluetooth devices say about themselves. Connecting to them happens in BluetoothCheck.kt.

const val HACKING = "Hacking tools"
const val TRACKERS = "Trackers"
const val CAMERAS = "Cameras"
const val DRONES = "Drones"
const val AUDIO = "Audio"
const val WEARABLES = "Wearables"
const val APPLE = "Apple"
const val ANDROID = "Android"
const val COMPUTERS = "Computers"
const val PERIPHERALS = "Peripherals"
const val HOME = "Smart home"
const val VEHICLES = "Vehicles"
const val BEACONS = "Beacons"
const val OTHERS = "Other"

// From what deserves a closer look to what does not.
val BLUETOOTH_GROUPS = listOf(HACKING, TRACKERS, CAMERAS, DRONES, AUDIO, WEARABLES, APPLE, ANDROID, COMPUTERS, PERIPHERALS, HOME, VEHICLES,
  BEACONS, OTHERS)

// What a name can say about the kind of thing it belongs to.
private val WORDS = listOf(
  HACKING to "flipper|chameleon|proxmark",
  CAMERAS to "gopro|insta360|camera|glasses|\\b(osmo|eos)",
  AUDIO to "buds|airpods|earphone|headphone|headset|speaker|soundbar|soundcore|jabra|\\b(jbl|bose|wh-|wf-)",
  WEARABLES to "watch|fitbit|forerunner|fenix|whoop|\\b(band|oura)\\b",
  PERIPHERALS to "keyboard|mouse|printer|laserjet|officejet|deskjet|ecotank|controller|\\bmx ",
  HOME to "webos|bravia|chromecast|lamp|bulb|govee|ledble|thermo|\\b(lock|nuki)|\\b(tv|hue)\\b",
  VEHICLES to "tesla|scooter|e-?bike").map { (group, words) -> group to Regex(words, RegexOption.IGNORE_CASE) }

// Companies and services that mostly stand for one kind of thing, the most telling ones first, by their numbers in the official list:
// bluetooth.com/specifications/assigned-numbers
private val NUMBERS = tableOf(
  HACKING to mapOf("Flipper Zero" to "3080", "Black Flipper Zero" to "3081", "White Flipper Zero" to "3082",
    "Transparent Flipper Zero" to "3083"),
  TRACKERS to mapOf("Tile tracker" to "067c feed feec", "Chipolo tracker" to "08c3 fe33", "Pebblebee tracker" to "fa25"),
  CAMERAS to mapOf("GoPro" to "02f2 fea5 fea6", "Insta360" to "10d7 fc2d fc2e fc2f fc30", "Nikon" to "0399", "Fujifilm" to "04d8",
    "Arlo" to "0c19", "Axon camera or Taser" to "034d fe6b fe6c fc81", "Meta smart glasses" to "0d53",
    "Meta glasses or headset" to "01ab 058e fd5f", "Snap glasses" to "03c2 fe45", "Vuzix glasses" to "060c"),
  DRONES to mapOf("DJI" to "08aa"),
  AUDIO to mapOf("Bose" to "009e febe fe21 fdd2 fc8f", "JBL or Harman" to "0057 075a fddf fc39 fc69 fc7e", "Jabra" to "feff",
    "Sennheiser" to "0494 fdce", "Sonos" to "05a7 fe07", "Marshall" to "065a fccd", "Bang & Olufsen" to "0103", "Beats" to "00cc",
    "Shure" to "04ad fd04", "Skullcandy" to "07c9", "Plantronics" to "0055 fed5"),
  WEARABLES to mapOf("Garmin" to "0087 fe1f", "Fitbit" to "fd62 fd63", "Polar" to "006b feee", "Suunto" to "009f", "Withings" to "03ff",
    "Amazfit" to "0157 fee0", "Oura" to "02b2", "Wahoo" to "01fc", "Heart rate sensor" to "180d", "Running sensor" to "1814",
    "Cycling sensor" to "1816 1818", "Fitness machine" to "1826"),
  ANDROID to mapOf("Android device" to "fef3 fcf1", "Google" to "00e0 018e", "Motorola" to "fc7c", "OnePlus" to "072f", "Oppo" to "079a",
    "Vivo" to "0837", "Honor" to "09c6 fcf7 fcf8"),
  PERIPHERALS to mapOf("HP" to "0065 fe78", "Canon" to "01a9", "Epson" to "0040", "Brother" to "0755", "Lexmark" to "025d",
    "Zebra" to "01f1 fe79", "Logitech" to "01da fe61", "Cisco" to "021b", "Poly" to "059e", "Yealink" to "0850", "Nintendo" to "0553",
    "Valve" to "055d", "Razer" to "068e", "SteelSeries" to "0111", "Keyboard or mouse" to "1812"),
  HOME to mapOf("Philips Hue" to "060f fe0f", "Philips" to "01dd", "Tuya" to "07d0 fd50", "SwitchBot" to "0969 fd3d", "Shelly" to "0ba9",
    "BTHome sensor" to "fcd2", "Xiaomi sensor" to "fe95", "Amazon device" to "0171", "Google Nest" to "01b5 feaf",
    "Roku" to "07a2", "LG" to "00c4 feb9", "Netatmo" to "0155", "Eve" to "00ce", "Aqara" to "0b27", "Wyze" to "0870 fd7b",
    "Yale lock" to "0bde", "August lock" to "01d1 fe24", "Assa Abloy lock" to "012e", "Somfy" to "05c8", "Velux" to "06e7",
    "Bosch" to "02a6 fde8", "Gardena" to "0426", "iRobot" to "0600", "Dyson" to "0a12", "Miele" to "0bc1", "Nespresso" to "0225",
    "Oral-B toothbrush" to "00dc", "Ruuvi sensor" to "0499", "Environment sensor" to "181a", "Matter device" to "fff6"),
  VEHICLES to mapOf("Tesla" to "022b fe96", "Volkswagen" to "011f fe30", "Audi" to "010e", "Porsche" to "0120", "Mercedes-Benz" to "017c",
    "Volvo" to "fd57", "Ford" to "0723", "Toyota" to "0977", "Hyundai" to "0826", "Renault" to "07fc", "Peugeot or Citroën" to "0a88",
    "Cowboy bike" to "05e8", "VanMoof bike" to "0a4f", "Ninebot scooter" to "0f1f"),
  BEACONS to mapOf("Estimote" to "015d fe9a", "Kontakt.io" to "fe6a", "Radius Networks" to "0118", "Minew" to "0639"),
  OTHERS to mapOf("Microsoft" to "0006", "Samsung" to "0075", "Sony" to "012d", "Huawei" to "027d", "Xiaomi" to "038f", "Lenovo" to "02c5",
    "Dell" to "041e", "Nothing" to "0ccb", "Anker" to "0cc2"))

// What a device is to older Bluetooth, by the same list. The numbers that end in 00 only say so roughly, and stand in for those that
// are not here. Medical devices are left out, as that is nobody's business.
private val CLASSES = tableOf(
  CAMERAS to mapOf("Video camera" to "430", "Camcorder" to "434", "Camera" to "620", "Smart glasses" to "714"),
  AUDIO to mapOf("Audio device" to "400", "Headset" to "404", "Hands-free set" to "408", "Microphone" to "410", "Speaker" to "414",
    "Headphones" to "418"),
  WEARABLES to mapOf("Wearable" to "700", "Watch" to "704"),
  ANDROID to mapOf("Phone" to "200", "Tablet" to "11c"),
  COMPUTERS to mapOf("Computer" to "100", "Desktop" to "104", "Laptop" to "10c"),
  PERIPHERALS to mapOf("Peripheral" to "500", "Game controller" to "504 508", "Remote control" to "50c", "Card reader" to "518",
    "Barcode scanner" to "520", "Keyboard" to "540", "Mouse" to "580", "Keyboard and mouse" to "5c0", "Printer or scanner" to "600",
    "Scanner" to "640", "Printer" to "680"),
  HOME to mapOf("Set-top box" to "424", "Monitor" to "438", "TV" to "43c"),
  VEHICLES to mapOf("Car audio" to "420"),
  OTHERS to mapOf("Access point" to "300", "Toy" to "800"))

private fun tableOf(vararg groups: Pair<String, Map<String, String>>) = groups.flatMap { (group, names) ->
  names.flatMap { (name, numbers) -> numbers.split(" ").map { it.toInt(16) to Identity(group, name) } }
}.toMap()

// What a device says it can do, the most telling ones first. From the same list, and for Nordic's from their own at
// github.com/NordicSemiconductor/bluetooth-numbers-database. Again nothing medical.
private val SERVICES = mapOf(MATTER_SETUP to "Matter setup", MESH_SETUP to "Mesh setup", SERIAL_PORT to "Serial port",
  0xfe59 to "Firmware update", 0x1812 to "Keyboard or mouse", 0x1825 to "File transfer", 0x1820 to "Internet access",
  0x184d to "Microphone", 0x184e to "Audio", 0x184f to "Audio broadcasts", 0x1852 to "Audio broadcasts", 0x1856 to "Audio broadcasts",
  0x184b to "Phone calls", 0x184c to "Phone calls", 0x1848 to "Media control", 0x1849 to "Media control", 0x1844 to "Volume control",
  0x1819 to "Location", 0x181a to "Sensor readings", 0x1826 to "Fitness machine", 0x1828 to "Mesh network", 0x1857 to "Shelf label",
  0x1802 to "Alert sound", 0x1805 to "Time", 0x180f to "Battery level", 0x180a to "Device information",
  // Only older Bluetooth has these
  0x112f to "Contacts", 0x1132 to "Messages", 0x112d to "SIM card", 0x1103 to "Modem", 0x1105 to "File transfer", 0x1106 to "File transfer",
  0x1116 to "Internet access", 0x1115 to "Networking", 0x1124 to "Keyboard or mouse", 0x1108 to "Phone calls", 0x1112 to "Phone calls",
  0x111e to "Phone calls", 0x111f to "Phone calls", 0x110a to "Audio", 0x110b to "Audio", 0x110c to "Media control",
  0x110e to "Media control", 0x1200 to "Device information")
private val NOTHING_SPECIAL = setOf(0x1800, 0x1801)  // Every device with low energy has these
private val OFFICIAL = Regex("0000(....)-0000-1000-8000-00805f9b34fb")
private const val NORDIC_SERIAL_PORT = "6e400001-b5a3-f393-e0a9-e50e24dcca9e"  // The same, with a long number of its own

// Everything a device turned out to have, by name where that is known.
fun describe(services: Collection<UUID>): String {
  val numbers = services.map { numberOf(it.toString()) } - NOTHING_SPECIAL
  val names = SERVICES.filterKeys { it in numbers }.values.distinct()
  val others = numbers.count { it !in SERVICES }
  return (names + listOfNotNull("$others unknown".takeIf { others > 0 })).joinToString(", ").ifEmpty { "None" }
}

private fun numberOf(uuid: String): Int? {
  return if (uuid == NORDIC_SERIAL_PORT) SERIAL_PORT else OFFICIAL.matchEntire(uuid)?.groupValues?.get(1)?.toInt(16)
}

// Small boards that add Bluetooth to whatever someone builds. Thieves do so too: usenix.org/system/files/sec19-bhaskar.pdf
private val BOARD = Regex("^(HC-0[56]|RNBT-)")
private val BOARD_MAKERS = setOf("Roving Networks", "Shenzhen Bolutek Technology Co.,Ltd.")
private const val NO_KIND = 0x1f00

const val MICROSOFT_ID = 0x0006
const val APPLE_ID = 0x004c
const val SONY_ID = 0x012d

const val SAMSUNG_TAG = 0xfd5a
const val SAMSUNG_OFFLINE = 0xfd69
const val ANY_TRACKER = 0xfcb2  // The format Apple and Google agreed on, so phones can warn about every brand
const val EDDYSTONE = 0xfeaa    // Google's beacons, and later its Find Hub trackers
const val FAST_PAIR = 0xfe2c
const val REMOTE_ID = 0xfffa
const val MATTER_SETUP = 0xfff6
const val MESH_SETUP = 0x1827
const val SERIAL_PORT = 0x1101
val NETWORKS = listOf("Unknown", "Find My", "Find Hub", "Samsung", "Amazon")

val BATTERY_WORDS = listOf("Full", "Medium", "Low", "Critical")

val AIRPODS = mapOf("0220" to "AirPods", "0F20" to "AirPods 2", "1320" to "AirPods 3", "1920" to "AirPods 4",
  "1B20" to "AirPods 4 ANC", "0E20" to "AirPods Pro", "1420" to "AirPods Pro 2", "2420" to "AirPods Pro 2",
  "2720" to "AirPods Pro 3", "0A20" to "AirPods Max", "1F20" to "AirPods Max", "0320" to "Powerbeats3",
  "0520" to "BeatsX", "0620" to "Beats Solo3", "0920" to "Beats Studio3", "1020" to "Beats Flex", "0B20" to "Powerbeats Pro",
  "0C20" to "Beats Solo Pro", "0D20" to "Powerbeats4", "1120" to "Beats Studio Buds", "1220" to "Beats Fit Pro",
  "1620" to "Beats Studio Buds+", "1720" to "Beats Studio Pro", "1D20" to "Powerbeats Pro 2", "2520" to "Beats Solo 4",
  "2620" to "Beats Solo Buds")
val ONE_BATTERY = setOf("AirPods Max", "Powerbeats3", "BeatsX", "Beats Solo3", "Beats Studio3", "Beats Flex", "Beats Solo Pro",
  "Powerbeats4", "Beats Studio Pro", "Beats Solo 4")

val APPLE_ACTIVITY = mapOf(3 to "Idle", 5 to "Playing audio", 7 to "In use", 9 to "Playing video", 10 to "On a wrist",
  11 to "Recently used", 13 to "Driving", 14 to "On a call")
val APPLE_ACTIONS = mapOf(5 to "Setting up a watch", 8 to "Asking for Wi-Fi", 9 to "Being set up", 12 to "Apple Pay", 15 to "Took a call",
  16 to "Ended a call")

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

const val PARTS_KEPT = 50

val LOW_ENERGY = Regex("^LE[-_]")  // In front of the name of what also has the older kind of Bluetooth
val TESLA = Regex("S[0-9a-f]{16}[CDPR]")  // Has a number for a name
const val TESLA_BEACON = "74278bda-b644-4520-8f0c-720eaf059935"

// All that one address sent: chains of parts, each a length, a type and its contents.
class Advert {
  var name = ""
    private set
  var kind = 0  // What it is to older Bluetooth
    private set
  var answeredAt: Long? = null  // When it last told so
    private set
  private var abilities = emptyList<String>()  // What it can do, by older Bluetooth
  val offers get() = (SERVICES.filterKeys { it in services }.values + abilities).distinct()
  var isPairing: Boolean? = null  // Null until it says so. It is meant to do that for three minutes at most
    private set
  var appearance = 0
    private set
  val makers = Recent<Int, List<Int>>(PARTS_KEPT)
  val services = Recent<Int, List<Int>>(PARTS_KEPT)  // Every service it names, with what it says for it
  val apple = Recent<Int, List<Int>>(PARTS_KEPT)     // Apple packs several messages of its own into one
  var latest = emptyMap<Int, List<Int>>()            // The last of those, as some are only sent while something is going on
    private set

  fun add(message: ByteArray) = also {
    eachPart(message.map { it.toInt() and 0xff }, { 1 + it[0] }) { part -> if (part.size > 1) read(part[1], part.drop(2)) }
  }

  // Its answer to a search for older Bluetooth.
  fun add(name: String?, kind: Int, now: Long, abilities: List<String> = emptyList()) = also {
    this.abilities = abilities
    this.name = name.orEmpty().ifEmpty { this.name }
    this.kind = kind
    answeredAt = now
  }

  private fun read(type: Int, part: List<Int>) {
    if (type == 0x08 || type == 0x09) name = textFrom(part).replace(LOW_ENERGY, "").replace(TESLA, "Tesla")
    if (type == 0x02 || type == 0x03) for (pair in part.chunked(2)) if (pair.size == 2) services.putIfAbsent(little(pair), emptyList())
    if (type == 0x01 && part.isNotEmpty() && (isPairing != null || part[0] and 1 == 1)) isPairing = part[0] and 1 == 1
    if (type == 0x06 || type == 0x07) {
      val sent = NORDIC_SERIAL_PORT.replace("-", "").chunked(2).reversed().joinToString("")
      if (part.chunked(16).any { hex(it).equals(sent, ignoreCase = true) }) services.putIfAbsent(SERIAL_PORT, emptyList())
    }
    if (part.size < 2) return
    if (type == 0x19) appearance = little(part)
    if (type == 0x16) services[little(part.take(2))] = part.drop(2)
    if (type != 0xff) return
    makers[little(part.take(2))] = part.drop(2)
    if (little(part.take(2)) != APPLE_ID) return
    latest = buildMap { eachPart(part.drop(2), { 2 + it[1] }) { put(it[0], it.drop(2)) } }
    apple.putAll(latest)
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

// The group comes from its name, or else from what it broadcasts, what it says it looks like, and who made it.
fun identify(advert: Advert, maker: String? = null): Identity {
  val known = NUMBERS.entries.find { it.key in advert.makers || it.key in advert.services }?.value
  val sure = droneFrom(advert) ?: trackerFrom(advert) ?: cameraFrom(advert) ?: audioFrom(advert) ?: beaconFrom(advert)
    ?: computerFrom(advert)
  val found = sure ?: classicFrom(advert, maker) ?: known ?: Identity(OTHERS, "Unknown device")
  val group = WORDS.find { it.second in advert.name }?.first ?: sure?.group ?: groupOf(advert.appearance) ?: found.group
  val warning = if (group == HACKING) "Can copy badges" else if ("glasses" in found.name) "Can film" else null
  return Identity(group, found.name, mapOf("Watch out" to warning) + found.facts)
}

// The first ten bits are the kind of thing. Hearing aids and other medical devices stay without one, as that is nobody's business.
private fun groupOf(appearance: Int) = when (appearance shr 6) {
  8, 9 -> TRACKERS
  38 -> DRONES
  10, 33, 34, 37, 39 -> AUDIO
  3, 13, 17, 18 -> WEARABLES
  6, 11, 15, 42 -> PERIPHERALS
  5, 12, in 19..32, 36, 40, 43 -> HOME
  35 -> VEHICLES
  else -> null
}

private fun trackerFrom(advert: Advert): Identity? {
  advert.apple[0x12]?.let { return appleTracker(it) }
  advert.services[SAMSUNG_TAG]?.let { return samsungTracker(it) }
  val shared = advert.services[ANY_TRACKER].orEmpty()
  if (shared.size > 1) return tracker(NETWORKS.getOrElse(shared[0]) { "Unknown" } + " tracker", isAway = shared[1] and 1 == 0)
  val google = advert.services[EDDYSTONE]?.firstOrNull()
  return if (google == 0x40 || google == 0x41) tracker("Find Hub tracker", isAway = google == 0x41) else null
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

private fun cameraFrom(advert: Advert): Identity? {
  return if (advert.makers[SONY_ID]?.take(2) == listOf(3, 0)) Identity(CAMERAS, "Sony camera") else null
}

private fun audioFrom(advert: Advert): Identity? {
  advert.apple[0x07]?.let { return airPods(it) }
  val lost = advert.apple[0x12].orEmpty()
  if (lost.size == 25 && lost[0] shr 4 and 3 == 3) return Identity(AUDIO, "AirPods", mapOf("Activity" to "Away from owner"))
  val listed = WHISPERPAIR.keys.find { it.equals(advert.name, ignoreCase = true) || it == "Sony ${advert.name}" }
  advert.services[FAST_PAIR]?.let { return fastPair(it, listed, groupOf(advert.appearance) ?: AUDIO) }
  return listed?.let { Identity(AUDIO, it, AFFECTED) }
}

private fun airPods(part: List<Int>): Identity {
  if (part.size < 6 || part[0] != 1) return Identity(AUDIO, "AirPods or Beats")
  val name = AIRPODS[hex(part.subList(1, 3))] ?: "AirPods or Beats"
  val charging = part[5] shr 4
  val one = charge(10 * (part[4] and 15), charging and 1 != 0)
  val other = charge(10 * (part[4] shr 4), charging and 2 != 0)
  if (name in ONE_BATTERY) return Identity(AUDIO, name, mapOf("Battery" to one))
  val isInCase = part[3] and 0x14 != 0
  val isLeftFirst = part[3] and 0x20 != 0
  return Identity(AUDIO, name, mapOf(
    "Activity" to if (isInCase) "In the case" else if (part[3] and 0x0a != 0) "In ears" else null,
    "Left battery" to if (isLeftFirst) one else other,
    "Right battery" to if (isLeftFirst) other else one,
    "Case battery" to charge(10 * (part[5] and 15), charging and 4 != 0)))
}

private fun charge(percent: Int, isCharging: Boolean): String? {
  if (percent > 100) return null
  return if (isCharging) "$percent%, charging" else "$percent%"
}

// Three bytes are the model, sent only while pairing. Otherwise it is a list of short fields, some with batteries.
private fun fastPair(data: List<Int>, listed: String?, group: String): Identity {
  val number = hex(data)
  val model = WHISPERPAIR.entries.find { number in it.value }?.key ?: listed
  val facts = if (model == null) HashMap<String, String?>() else HashMap(AFFECTED)
  facts["Pairing mode"] = if (data.size == 3) "On" else "Off"
  if (data.size == 3) facts["Model ID"] = number
  if (data.size > 3) eachPart(data.drop(1), { 1 + (it[0] shr 4) }) { field ->
    if (field[0] and 15 !in 3..4) return@eachPart
    for ((label, value) in listOf("Left", "Right", "Case").zip(field.drop(1))) facts["$label battery"] = charge(value and 127, value > 127)
  }
  return Identity(if (model == null) group else AUDIO, model ?: "Fast Pair accessory", facts)
}

private fun beaconFrom(advert: Advert): Identity? {
  val apple = advert.apple[0x02].orEmpty()
  if (apple.size == 21) {
    val digits = hex(apple.take(16)).lowercase()
    val id = listOf(0..7, 8..11, 12..15, 16..19, 20..31).joinToString("-") { digits.substring(it) }
    if (id == TESLA_BEACON) return Identity(VEHICLES, "Tesla")
    return Identity(BEACONS, "iBeacon", mapOf(
      "UUID" to id, "Major, minor" to "${big(apple.subList(16, 18))}, ${big(apple.subList(18, 20))}"))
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
  if (0x06 in advert.apple) return Identity(HOME, "HomeKit accessory")
  if (APPLE_ID in advert.makers) return appleComputer(advert)
  if (SAMSUNG_OFFLINE in advert.services) return Identity(ANDROID, "Samsung Galaxy", mapOf("Activity" to "Offline"))
  return advert.makers[MICROSOFT_ID]?.takeIf { it.size > 2 }?.let { windowsComputer(it) }
}

// Also phones that are linked to one, and accessories that would like to be.
private fun windowsComputer(data: List<Int>): Identity? {
  if (data[0] == 3) return Identity(PERIPHERALS, "Swift Pair accessory", mapOf("Pairing mode" to "On"))
  if (data[0] != 1) return null
  val kind = data[1] and 31
  val group = when (kind) { 6, 7 -> APPLE; 8 -> ANDROID; else -> COMPUTERS }
  val sharing = if (data[2] and 1 == 1) "Everyone" else "Own devices"
  return Identity(group, WINDOWS_KINDS[kind] ?: "Windows device", mapOf("Nearby sharing" to sharing))
}

private fun classicFrom(advert: Advert, maker: String?): Identity? {
  val isBoard = BOARD in advert.name || maker in BOARD_MAKERS
  if (isBoard && advert.kind == NO_KIND) return Identity(HACKING, "Serial module", mapOf("Watch out" to "Used in skimmers"))
  val found = CLASSES[advert.kind] ?: CLASSES[advert.kind and 0x1f00] ?: return null
  val isApple = maker == "Apple, Inc." && found.group in listOf(ANDROID, COMPUTERS)
  return if (isApple) Identity(APPLE, found.name) else found
}

private fun appleComputer(advert: Advert): Identity {
  val parts = advert.apple
  val state = parts[0x10]?.takeIf { it.size > 1 }
  val hotspot = parts[0x0e]?.takeIf { it.size > 5 }
  val isWatch = 0x0b in parts || state != null && state[0] and 15 == 10
  val name = when {
    isWatch -> "Apple Watch"
    hotspot != null -> "iPhone or iPad"
    0x09 in parts -> "Apple TV or Mac"
    else -> "Apple device"
  }
  return Identity(if (isWatch) WEARABLES else APPLE, name, mapOf(
    "Activity" to when {
      0x0e in advert.latest -> "Hotspot on"
      0x05 in advert.latest -> "Sharing by AirDrop"
      else -> APPLE_ACTIONS[advert.latest[0x0f]?.getOrNull(1)] ?: state?.let { APPLE_ACTIVITY[it[0] and 15] }
    },
    "Wi-Fi" to state?.let { if (it[1] and 4 != 0) "On" else "Off" },
    "IP address" to parts[0x09]?.takeIf { it.size == 6 }?.drop(2)?.joinToString("."),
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
