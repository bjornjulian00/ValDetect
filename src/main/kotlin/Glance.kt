package nl.valdetect

// What of a device goes on its card, so that a long list can be read at a glance. The colour says how safe it is.

// From quiet to loud. A side door is a second way in, so it comes after how safe the front door is.
enum class Tone { PLAIN, SIDE_DOOR, SAFE, COMPANY, WEAK, ALERT }

data class Mark(val text: String, val tone: Tone = Tone.PLAIN)

// A card starts with a block, as loud as its loudest mark. That holds a number or else a picture, and a note below it.
class Card(val title: String, val marks: List<Mark>, val rest: String = "", val number: String = "", val note: String = "",
  val tone: Tone = marks.firstOrNull()?.tone ?: Tone.PLAIN)

private val SECURITY = mapOf("Open" to Tone.ALERT, "WEP" to Tone.ALERT, "WPA" to Tone.ALERT, "WPA2" to Tone.WEAK, "WPA2/3" to Tone.WEAK,
  "OWE" to Tone.WEAK, "WPA3" to Tone.SAFE, "WPA2-E" to Tone.COMPANY, "WPA3-E" to Tone.COMPANY)
private val PLAIN = listOf("Standard", "Type", "Altitude", "Speed", "Activity", "Button", "Command", "State", "Window", "Spreading factor",
  "Programme", "Protocol")

// The loudest first. The rest of the facts wait in the details.
fun marksOf(facts: Map<String, String>) = facts.mapNotNull { (label, value) -> markOf(label, value) }.sortedByDescending { it.tone }

private fun markOf(label: String, value: String): Mark? = when (label) {
  "Security" -> Mark(value, SECURITY[value] ?: Tone.PLAIN)
  "WPS" -> Mark("WPS", Tone.SIDE_DOOR)
  "Channel" -> Mark("Ch $value")
  "Band" -> Mark(value)
  "Clients" -> Mark(if (value == "1") "1 client" else "$value clients")
  "Encryption" -> encryptionMark(value)
  "Code" -> if (value.startsWith("Fixed")) Mark("Fixed code", Tone.ALERT) else Mark("Rolling code", Tone.SAFE)
  "Can be copied" -> if (value == "Yes") Mark("Easy to copy", Tone.ALERT) else if (value == WITH_KEYS) Mark("Hard to copy", Tone.SAFE)
    else Mark("Copy may work", Tone.WEAK)
  "Owner" -> if (value == "Away") Mark("Owner away", Tone.ALERT) else Mark("Owner near", Tone.SAFE)
  "WhisperPair" -> Mark("WhisperPair", Tone.ALERT)
  "Watch out", "Blocks" -> Mark(value, Tone.ALERT)
  "This phone" -> if (value == "Registered") Mark("This phone") else null
  "Pairing mode" -> if (value == "On") Mark("Pairing", Tone.WEAK) else null
  "Nearby sharing" -> if (value == "Everyone") Mark("Shares with everyone", Tone.WEAK) else null
  "Case" -> if (value == "Open") Mark("Case open", Tone.WEAK) else null
  "Battery" -> if (value == "Low" || value == "Critical") Mark("Battery low") else null
  in PLAIN -> Mark(value.substringBefore(" ("))
  else -> null
}

private fun encryptionMark(value: String) = when {
  value == "None" -> Mark("Not encrypted", Tone.ALERT)
  value.startsWith("None") -> Mark("Signed", Tone.SAFE)  // Anyone can read it, but nobody can make one up
  "broken" in value -> Mark("Broken encryption", Tone.ALERT)
  value == "S0" || value == "3DES" -> Mark("Old encryption", Tone.WEAK)
  else -> Mark("Encrypted", Tone.SAFE)
}
