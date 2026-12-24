package nl.valdetect

import kotlin.test.*

// The answers are the ones in NXP's data sheets.
class BadgesTest {
  private fun read(number: String, kind: Int, vararg answers: Pair<String, String>, standard: String = TYPE_A): Sighting {
    return badgeFrom(standard, number, kind, "") { mapOf(*answers)[it] ?: "" }
  }

  @Test
  fun knowsBadgesByTheirVersion() {
    val smart = mapOf("0401010002180591AF" to "MIFARE DESFire", "0401013300160591AF" to "MIFARE DESFire EV3",
      "0408013000130591AF" to "MIFARE DESFire Light", "040101A0001C0591AF" to "MIFARE DUOX", "0402011100160491AF" to "MIFARE Plus EV1",
      "0404023000110591AF" to "NTAG DNA", "6D00" to "Smart card")
    for ((answer, name) in smart) assertEquals(name, read("04A1B2C3D4E5F6", SMART, "9060000000" to answer).name)
    val small = mapOf("0004040201001103" to "NTAG215", "0004040502021303" to "NTAG", "0004030101000B03" to "MIFARE Ultralight EV1",
      "" to "MIFARE Ultralight")
    for ((answer, name) in small) assertEquals(name, read("04A1B2C3D4E5F6", 0, "60" to answer).name)
    assertEquals("MIFARE Ultralight C", read("04A1B2C3D4E5F6", 0, "1A00" to "AF0102030405060708").name)
  }

  @Test
  fun saysWhatCanBeCopied() {
    val classic = read("1234ABCD", 0x08)
    assertEquals("MIFARE Classic 1K, Number 1234ABCD", "${classic.name}, ${classic.where}")
    assertEquals(mapOf("Can be copied" to "Yes", "Encryption" to "Crypto1 (broken)", "Number" to "Permanent", "Radio standard" to TYPE_A), classic.facts)
    val hybrid = read("04A1B2C3D4E5F6", 0x38)
    assertEquals("MIFARE Classic 4K on a smart card", hybrid.name)
    assertEquals("Only the Classic side", hybrid.facts["Can be copied"])
    assertEquals("NXP", hybrid.facts["Chip maker"])
  }

  @Test
  fun keepsOneRowForNumbersThatChange() {
    val answer = "00A4040C07A0000002471001" to "9000"
    val passport = read("08A1B2C3", SMART, answer)
    assertEquals("Passport or identity card, Randomized number", "${passport.name}, ${passport.where}")
    assertEquals(read("08D4E5F6", SMART, answer).key, passport.key)
    assertEquals("Texas Instruments", read("E007A1B2C3D4E5F6", SMART, standard = VICINITY).facts["Chip maker"])
  }
}
