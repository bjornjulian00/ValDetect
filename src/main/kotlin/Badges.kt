package nl.valdetect

// Badges held against the phone. They are only asked what they tell any reader: their version, and what they are for.

const val TYPE_A = "ISO 14443-A"
const val TYPE_B = "ISO 14443-B"
const val VICINITY = "ISO 15693"
const val FELICA = "FeliCa"

const val NXP = "04"
val CHIP_MAKERS = mapOf("02" to "STMicroelectronics", NXP to "NXP", "05" to "Infineon", "07" to "Texas Instruments",
  "16" to "EM Microelectronic", "1D" to "Fudan")

class Badge(val name: String, val encryption: String? = null, val copying: String? = null)

const val WITH_KEYS = "Not without its keys"
const val DEPENDS = "Depends on its settings"
const val SMART = 0x20  // The bit that says a badge can do more than hand over its memory
val CLASSICS = mapOf(0x08 to "1K", 0x09 to "Mini", 0x18 to "4K", 0x19 to "2K")
val DESFIRES = listOf(
  Badge("MIFARE DESFire", "3DES", "With lab equipment"),
  Badge("MIFARE DESFire EV1", "3DES or AES", WITH_KEYS),
  Badge("MIFARE DESFire EV2", "3DES or AES", WITH_KEYS),
  Badge("MIFARE DESFire EV3", "3DES or AES", WITH_KEYS))
val NTAGS = mapOf("0201000F" to "NTAG213", "02010011" to "NTAG215", "02010013" to "NTAG216")  // From subtype to size

// What a smart card can be for, by the message that selects it.
val PURPOSES = mapOf(
  "00A404000AA000000440000101000100" to Badge("HID Seos", "AES", WITH_KEYS),
  "00A4040009A0000003080000100000" to Badge("PIV card"),
  "00A4040008A0000006472F000100" to Badge("FIDO security key"),
  "00A4040C07A0000002471001" to Badge("Passport or identity card"),
  "00A404000E325041592E5359532E444446303100" to Badge("Bank card or phone wallet"))

// Kind and history are what a badge says about itself unasked. Ask sends it something and gives its answer. All in hexadecimal.
fun badgeFrom(standard: String, number: String, kind: Int, history: String, ask: (String) -> String): Sighting {
  val badge = when {
    standard == VICINITY -> Badge("ISO 15693 tag")
    standard == FELICA -> Badge("FeliCa card")
    kind and 0x19 in CLASSICS -> classic(kind)
    kind == 0 -> smallTag(number, ask)
    else -> smartCard(history, ask)
  }
  val isRandom = standard == TYPE_A && number.length == 8 && number.startsWith("08")
  val maker = if (standard == VICINITY) number.drop(2).take(2) else if (number.length > 8) number.take(2) else ""
  val where = if (isRandom) "Randomized number" else "Number $number"
  return Sighting(if (isRandom) badge.name else number, badge.name, where, 0, mapOf(
    "Can be copied" to badge.copying,
    "Encryption" to badge.encryption,
    "Number" to if (isRandom) "Randomized continually" else if (standard == TYPE_B) null else "Permanent",
    "Chip maker" to CHIP_MAKERS[maker],
    "Radio standard" to standard))
}

private fun classic(kind: Int): Badge {
  val name = "MIFARE Classic ${CLASSICS[kind and 0x19]}"
  if (kind and SMART == 0) return Badge(name, "Crypto1 (broken)", "Yes")
  return Badge("$name on a smart card", "Crypto1 (broken) on the Classic side", "Only the Classic side")
}

private fun smallTag(number: String, ask: (String) -> String): Badge = byVersion(ask("60").drop(2)) ?: when {
  ask("1A00").startsWith("AF") -> Badge("MIFARE Ultralight C", "3DES", DEPENDS)
  number.startsWith(NXP) -> Badge("MIFARE Ultralight", "None", "Yes")
  else -> Badge("NFC tag", "None", "Yes")
}

private fun smartCard(history: String, ask: (String) -> String): Badge {
  if (history.startsWith("C105")) return Badge("MIFARE Plus", "AES", WITH_KEYS)
  return byVersion(ask("9060000000")) ?: PURPOSES.entries.find { ask(it.key).endsWith("9000") }?.value ?: Badge("Smart card")
}

// NXP's badges answer with a maker, type, subtype, version, revision, size and protocol, each a byte.
private fun byVersion(answer: String): Badge? {
  val parts = answer.chunked(2)
  if (parts.size < 7 || parts[0] != NXP) return null
  val version = parts[3].toInt(16)
  return when (parts[1].last()) {
    '1' -> if (version == 0xa0) Badge("MIFARE DUOX", "AES or ECC", WITH_KEYS) else DESFIRES.getOrNull(version and 15)
    '2' -> Badge("MIFARE Plus EV${version and 15}", "AES", WITH_KEYS)
    '3' -> if (version == 4) Badge("MIFARE Ultralight AES", "AES", DEPENDS) else Badge("MIFARE Ultralight EV1", "None", "Yes")
    '4' -> if (parts[6] == "05") Badge("NTAG DNA", "AES", WITH_KEYS) else Badge(NTAGS[answer.drop(4).take(8)] ?: "NTAG", "None", "Yes")
    '8' -> Badge("MIFARE DESFire Light", "AES", WITH_KEYS)
    else -> null
  }
}
