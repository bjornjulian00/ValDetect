package nl.valdetect

import kotlin.test.*

// Remembers what was last written to each register.
class PretendDongle(private val fineTune: Int = 1) : UsbLink {
  private val pages = Array(16) { IntArray(256) }
  private val system = IntArray(65536)
  private val tuner = IntArray(32)

  override fun send(value: Int, index: Int, data: ByteArray) {
    val block = index shr 8
    for (n in data.indices) {
      val byte = data[n].toInt() and 0xff
      if (block == 0) pages[index and 15][(value shr 8) + n] = byte
      if (block == SYSTEM_BLOCK) system[value + n] = byte
      if (block == BUS_BLOCK && n > 0) tuner[data[0] + n - 1] = byte
    }
  }

  override fun ask(value: Int, index: Int, count: Int): ByteArray {
    if (index shr 8 != BUS_BLOCK) return ByteArray(count) { system[value].toByte() }
    val answer = listOf(0x69, 0, backwards(0x40), 0, backwards(fineTune shl 4 or 5))
    return ByteArray(count) { answer[it].toByte() }
  }

  private fun backwards(value: Int) = Integer.reverse(value) ushr 24

  override fun startStream() {}
  override fun stopStream() {}
  override fun readStream(bytes: Int) = ByteArray(bytes)

  fun state() = tuner.drop(FIRST_REGISTER) + pages[0].toList() + pages[1].toList() + system.slice(0x3000..0x300f)
}

class DongleTest {
  private val rates = listOf(2_400_000, 1_920_000, 2_280_000, 2_000_000, 2_048_000)
  private val gains = listOf(197, 402, 496, 0)
  private val places = listOf(87_900_000, 100_000_000, 118_500_000, 156_800_000, 162_000_000, 227_360_000, 392_500_000, 433_920_000,
    446_100_000, 806_000_000, 868_950_000, 942_400_000, 1_090_000_000)

  // The number stands for how the maker's own driver leaves every register after each of these requests.
  @Test
  fun leavesTheSameRegistersAsTheMakersDriver() {
    val states = ArrayList<List<Int>>()
    for (fineTune in 0..2) {
      val pretend = PretendDongle(fineTune)
      val dongle = Dongle(pretend)
      assertTrue(dongle.start())
      for ((n, hz) in places.withIndex()) for (m in n..n + 1) {
        assertTrue(dongle.tune(hz, rates[m % 5], gains[m % 4]))
        states.add(pretend.state())
      }
      dongle.stop()
      states.add(pretend.state())
    }
    assertEquals(263_943_779, states.hashCode())
  }
}
