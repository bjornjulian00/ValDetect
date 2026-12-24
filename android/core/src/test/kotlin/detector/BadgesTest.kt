package detector

import kotlin.test.*

class BadgesTest {
  private fun read(number: String, kind: Int, vararg answers: Pair<String, String>, standard: String = TYPE_A, history: String = ""): Sighting {
    return badgeFrom(standard, number, kind, history) { mapOf(*answers)[it] ?: "" }
  }

  private fun version(answer: String) = read("04A1B2C3D4E5F6", SMART, "9060000000" to answer).name

  // The answers are the ones in NXP's data sheets.
  @Test
  fun knowsBadgesByTheirVersion() {
    assertEquals("MIFARE DESFire", version("0401010002180591AF"))
    assertEquals("MIFARE DESFire EV1", version("04010101001A0591AF"))
    assertEquals("MIFARE DESFire EV2", version("0401011200180591AF"))
    assertEquals("MIFARE DESFire EV3", version("0401013300160591AF"))
    assertEquals("MIFARE DESFire Light", version("0408013000130591AF"))
    assertEquals("MIFARE DUOX", version("040101A0001C0591AF"))
    assertEquals("MIFARE Plus EV1", version("0402011100160491AF"))
    assertEquals("NTAG DNA", version("0404023000110591AF"))
    assertEquals("Smart card", version("6D00"))
    assertEquals("NTAG215", read("04A1B2C3D4E5F6", 0, "60" to "0004040201001103").name)
    assertEquals("NTAG", read("04A1B2C3D4E5F6", 0, "60" to "0004040502021303").name)
    assertEquals("MIFARE Ultralight EV1", read("04A1B2C3D4E5F6", 0, "60" to "0004030101000B03").name)
    assertEquals("MIFARE Ultralight C", read("04A1B2C3D4E5F6", 0, "1A00" to "AF0102030405060708").name)
    assertEquals("MIFARE Ultralight", read("04A1B2C3D4E5F6", 0).name)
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
