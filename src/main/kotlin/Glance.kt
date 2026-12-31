package nl.valdetect

// What goes in a row of the list, so that a long one can be read at a glance: a name, a line about it, and a few labels that are always
// the same ones. Everything else waits on the page of the device. The colour of a label says how safe that is.

enum class Tone { PLAIN, SAFE, WEAK, ALERT }  // From quiet to loud

data class Mark(val text: String, val tone: Tone = Tone.PLAIN)

private val PLAIN = listOf("Activity", "Altitude", "Command", "Height", "Humidity", "Pressure", "Programme", "Speed", "State",
  "Temperature", "Window")

// What it is, who made it, and how it sends.
fun lineOf(device: Device): String {
  val facts = device.facts
  val parts = listOf(device.group, facts["Recognized as"] ?: facts["Maker"], facts["Network"], facts["Frequency"], facts["Type"],
    "Connectable".takeIf { facts[it] == "Yes" })
  return (parts.filterNotNull() - device.name).distinct().joinToString(" · ")
}

fun needsAttention(device: Device) = marksOf(device.facts).any { it.tone >= Tone.WEAK }

// What a company can do about it.
fun adviceOn(facts: Map<String, String>): List<String> {
  val advertised = facts["Offers"].orEmpty()
  val offers = advertised + facts["Services"].orEmpty()
  return facts.mapNotNull { (label, value) -> ADVICE[label to value] } + listOfNotNull(
    "It seems to wait for its owner, and the first one to set it up gets it. Finish that, or switch it off."
      .takeIf { " setup" in advertised },
    "It has a serial port, which apps use to control a device. Ask the maker whether it wants a code, and change the standard one."
      .takeIf { "Serial port" in offers },
    "It can get new firmware over Bluetooth. Ask the maker whether it refuses firmware that is not theirs."
      .takeIf { "Firmware update" in offers },
    "Its encryption is old or has a short key. Update it, or replace it if it handles anything confidential."
      .takeIf { facts["Encryption"]?.let(::encryptionMark) in WEAK_LINKS })
}

private val WEAK_LINKS = listOf(Mark("Old encryption", Tone.WEAK), Mark("Short key", Tone.WEAK))

private val ADVICE = mapOf(
  ("WhisperPair" to "Vulnerable unless patched") to
    "Without its update, a stranger nearby can take it over and listen in. Install the latest firmware with the maker's app.",
  ("Watch out" to "Can copy badges") to "Find out whose it is, and check whether your badges are of a kind that can be copied.",
  ("Watch out" to "Used in skimmers") to
    "Follow the signal, and check card readers and tills nearby for parts that do not belong. It can also be a hobby project.",
  ("Watch out" to "Can film") to "Agree on where these may be worn, and keep them out of rooms with confidential things.",
  ("Owner" to "Away") to "Its owner is not around. Look in bags, vehicles and parcels. It may be lost, or left there to follow someone.",
  ("Pairing mode" to "On") to
    "Anyone nearby can try to pair with it now. If nobody is setting it up, end pairing mode or switch it off.",
  ("Pairing" to "Works without a code") to
    "It asks for no code. Check that it only pairs after a press on its button, and prefer one with a code where it matters.",
  ("Pairing method" to "Legacy") to
    "It pairs in the oldest way. Someone who listens in at that moment can work out the key, so pair it where no strangers are near.",
  ("Nearby sharing" to "Everyone") to "Anyone nearby can offer it files. Set Nearby sharing in Windows to your own devices only.")

// The loudest first.
fun marksOf(facts: Map<String, String>) = facts.mapNotNull { (label, value) -> markOf(label, value) }.sortedByDescending { it.tone }

private fun markOf(label: String, value: String): Mark? = when (label) {
  "Encryption" -> encryptionMark(value)
  "Code" -> if (value.startsWith("Fixed")) Mark("Fixed code", Tone.ALERT) else Mark("Rolling code", Tone.SAFE)
  "Owner" -> if (value == "Away") Mark("Owner away", Tone.ALERT) else Mark("Owner near", Tone.SAFE)
  "WhisperPair" -> Mark("WhisperPair", Tone.ALERT)
  "Watch out", "Blocks" -> Mark(value, Tone.ALERT)
  "Pairing mode" -> if (value == "On") Mark("Pairing", Tone.WEAK) else null
  "Offers" -> if (value.contains(" setup")) Mark("Not set up", Tone.WEAK) else null
  "Pairing" -> if (value == "Works without a code") Mark("Pairs without a code", Tone.WEAK) else null
  "Nearby sharing" -> if (value == "Everyone") Mark("Shares with everyone", Tone.WEAK) else null
  "Case" -> if (value == "Open") Mark("Case open", Tone.WEAK) else null
  "Button" -> Mark("Button $value")
  in PLAIN -> Mark(value.substringBefore(" (").substringBefore(","))
  else -> null
}

private fun encryptionMark(value: String) = when {
  value == "None" -> Mark("Not encrypted", Tone.ALERT)
  value == "None, but signed" -> Mark("Signed", Tone.SAFE)  // Anyone can read it, but nobody can make one up
  value == "S0" || value.startsWith("E0") -> Mark("Old encryption", Tone.WEAK)
  value.endsWith(" bits") && !value.endsWith(" 128 bits") -> Mark("Short key", Tone.WEAK)
  else -> Mark("Encrypted", Tone.SAFE)
}
