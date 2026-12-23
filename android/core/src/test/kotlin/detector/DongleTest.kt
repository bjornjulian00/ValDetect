package detector

import kotlin.test.*

// driver.txt holds what every register on the dongle ended up as when the maker's own driver was given the
// same requests. Ours has to leave it in exactly the same state.

class PretendDongle(private val fineTune: Int) : UsbLink {
  private val pages = Array(16) { IntArray(256) }
  private val system = IntArray(65536)
  private val tuner = IntArray(32)

  override fun send(value: Int, index: Int, data: ByteArray) {
    val block = index shr 8
    if (block == BUS_BLOCK) {
      for (n in 1 until data.size) tuner[data[0] + n - 1] = data[n].toInt() and 0xff
      return
    }
    for (n in data.indices) {
      if (block == SYSTEM_BLOCK) system[value + n] = data[n].toInt() and 0xff
      if (block == 0) pages[index and 15][(value shr 8) + n] = data[n].toInt() and 0xff
    }
  }

  override fun ask(value: Int, index: Int, count: Int): ByteArray {
    val answer = ByteArray(count)
    if (index shr 8 == SYSTEM_BLOCK) answer[0] = system[value].toByte()
    if (index shr 8 != BUS_BLOCK) return answer
    val raw = intArrayOf(0x69, 0, backwards(0x40), 0, backwards(fineTune shl 4 or 5))
    for (n in 0 until count) answer[n] = raw[n].toByte()
    return answer
  }

  override fun startStream() {}
  override fun stopStream() {}

  override fun readStream(bytes: Int) = ByteArray(bytes)

  private fun backwards(value: Int) = Integer.reverse(value) ushr 24

  private fun written(values: IntArray, places: IntRange, format: String): String {
    return places.filter { values[it] != 0 }.joinToString("") { format.format(it, values[it]) }
  }

  fun state() = " tuner" + (5 until 32).joinToString("") { " %02x".format(tuner[it]) } +
    " page0" + written(pages[0], 0..255, " %02x=%02x") + " page1" + written(pages[1], 0..255, " %02x=%02x") +
    " system" + written(system, 0x3000..0x300f, " %04x=%02x")
}

class DongleTest {
  @Test
  fun leavesTheSameRegistersAsTheMakersDriver() {
    var pretend = PretendDongle(0)
    var dongle = Dongle(pretend)
    assertTrue(dongle.start())
    for (line in javaClass.getResource("/driver.txt")!!.readText().trim().lines()) {
      val request = line.substringBefore(" tuner").split(" ")
      if (request[1] == "closed") {
        dongle.stop()
        assertEquals(line, request.joinToString(" ") + pretend.state())
        pretend = PretendDongle(request[0].toInt() + 1)
        dongle = Dongle(pretend)
        dongle.start()
        continue
      }
      assertTrue(dongle.tune(request[1].toInt(), request[2].toInt(), request[3].toInt()))
      assertEquals(line, request.joinToString(" ") + pretend.state())
    }
  }
}
