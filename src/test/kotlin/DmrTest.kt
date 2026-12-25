package nl.valdetect

import kotlin.test.*

class DmrTest {
  private val pmr = TwoWay("PMR446", listOf(Channel(446_106_250, "Channel 9")))

  // One turn every 60 ms, with something in the middle that is not speech.
  private fun factsOf(middles: List<IntArray>): Map<String, String> {
    val turns = middles.mapIndexed { n, middle ->
      randomBits(132 - middle.size / 2, n + 1L) + middle + randomBits(444 - middle.size / 2, n + 100L)
    }
    val air = Air(446_100_000, TWO_WAY_RATE, 0.4)
    air.add(fourSteps(turns.reduce(IntArray::plus)), 446_106_250, -35.0)
    return pmr.detect(air.capture()).single().facts - "Frequency"
  }

  private fun factsOf(sync: Long, call: String): Map<String, String> {
    val quarters = bits(call).chunked(32) { quarter -> quarter.map { it - '0' }.toIntArray() }
    return factsOf(listOf(bitsOf(sync, 48)) + quarters.map { randomBits(8, 7) + it + randomBits(8, 8) } + randomBits(48, 9))
  }

  @Test
  fun readsTheColourCode() {
    val slot = bitsOf(golay(7 * 16 + 9).toLong(), 20)
    val middle = slot.copyOf(10) + bitsOf(0xDFF57D75DF5D, 48) + slot.copyOfRange(10, 20)
    assertEquals(mapOf("Type" to "DMR", "Sender" to "Repeater", "Colour code" to "7"), factsOf(List(6) { middle }))
  }

  // The decoder DSDcc reads the same callers in these.
  @Test
  fun readsWhoCallsWhom() {
    val open = mapOf("Type" to "DMR", "Sender" to "Repeater", "Caller" to "Radio 2041234", "Called" to "Group 9", "Encryption" to "None")
    assertEquals(open, factsOf(0x755FD7DF75F7, "05060f05000a0500030c0c0006000506"))
    val secret = mapOf("Type" to "DMR", "Sender" to "Handset", "Caller" to "Radio 2041234", "Called" to "Radio 2041299", "Encryption" to "On")
    assertEquals(secret, factsOf(0x7F7D5DD57DFD, "050f1705093ae4b1333c05a0ffa944c6"))
    assertEquals("Everyone", factsOf(0x755FD7DF75F7, "181839393939303030332d39122e2d06")["Called"])
  }

  @Test
  fun leavesOutADamagedCall() {
    assertEquals(mapOf("Type" to "DMR", "Sender" to "Repeater"), factsOf(0x755FD7DF75F7, "05060f05000a0500030c0c0006000507"))
  }
}
