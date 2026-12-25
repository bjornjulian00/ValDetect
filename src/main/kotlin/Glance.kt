package nl.valdetect

// What of a device goes on its card, so that a long list can be read at a glance: its name and a few labels, always the same ones.
// Everything else waits in the details. The colour of a label says how safe that is.

// From quiet to loud. A side door is a second way in, so it comes after how safe the front door is.
enum class Tone { PLAIN, SIDE_DOOR, SAFE, COMPANY, WEAK, ALERT }

data class Mark(val text: String, val tone: Tone = Tone.PLAIN)

// The aside says what the title belongs to, or how many there are of it. Below an unfolded stack a card has no picture, as that is
// right above it, so there is room for a note.
class Card(val title: String, val aside: String, val marks: List<Mark>, val note: String = "")

private val SECURITY = mapOf("Open" to Tone.ALERT, "WEP" to Tone.ALERT, "WPA" to Tone.ALERT, "WPA2" to Tone.WEAK, "WPA2/3" to Tone.WEAK,
  "OWE" to Tone.WEAK, "WPA3" to Tone.SAFE, "WPA2-E" to Tone.COMPANY, "WPA3-E" to Tone.COMPANY)
private val PLAIN = listOf("Activity", "Altitude", "Band", "Button", "Command", "Height", "Humidity", "Operator", "Pressure", "Programme",
  "Speed", "State", "Temperature", "Type", "Window")

// The loudest first.
fun marksOf(facts: Map<String, String>) = facts.mapNotNull { (label, value) -> markOf(label, value) }.sortedByDescending { it.tone }

private fun markOf(label: String, value: String): Mark? = when (label) {
  "Security" -> Mark(value, SECURITY[value] ?: Tone.PLAIN)
  "WPS" -> Mark("WPS", Tone.SIDE_DOOR)
  "Channel" -> Mark("Ch $value")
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
  in PLAIN -> Mark(value.substringBefore(" (").substringBefore(","))
  else -> null
}

private fun encryptionMark(value: String) = when {
  value == "None" -> Mark("Not encrypted", Tone.ALERT)
  value.startsWith("None") -> Mark("Signed", Tone.SAFE)  // Anyone can read it, but nobody can make one up
  "broken" in value -> Mark("Broken encryption", Tone.ALERT)
  value == "S0" || value == "3DES" -> Mark("Old encryption", Tone.WEAK)
  else -> Mark("Encrypted", Tone.SAFE)
}
