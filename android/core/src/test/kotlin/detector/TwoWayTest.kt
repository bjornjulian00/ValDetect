package detector

import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals

class TwoWayTest {
  private val channels = channelsFrom(446_006_250, 446_193_750, 12_500) { "Channel ${(it - 446_006_250) / 12_500 + 1}" }
  private val detector = TwoWay("PMR446", channels)

  private fun voice(tone: Double): Wave {
    return transmitFm(DoubleArray(48_000) {
      1500 * sin(2 * PI * 700 * it / 48_000) * sin(2 * PI * 3 * it / 48_000) + 400 * sin(2 * PI * tone * it / 48_000)
    }, 48_000.0)
  }

  private fun dmr(sync: Long, colour: Int): Wave {
    val bits = ArrayList<Int>()
    for (burst in 0 until 12) {
      val slot = bitsOf(golay(colour * 16 + 9).toLong(), 20)
      bits.addAll(randomBits(98, burst.toLong()).toList())
      bits.addAll(slot.take(10))
      bits.addAll(bitsOf(sync, 48).toList())
      bits.addAll(slot.drop(10))
      bits.addAll(randomBits(98, burst + 100L).toList())
      bits.addAll(randomBits(24, burst + 200L).toList())
    }
    val levels = doubleArrayOf(648.0, 1944.0, -648.0, -1944.0)
    val symbols = DoubleArray(bits.size / 2) { levels[bits[2 * it] * 2 + bits[2 * it + 1]] }
    return transmitFm(shape(symbols, 10, rootCosine(0.2, 10, 8)), 48_000.0)
  }

  @Test
  fun findsVoiceAndItsTone() {
    val air = Air(446_100_000, TWO_WAY_RATE, 1.0)
    air.add(voice(88.5), 446_043_750, -30.0)
    air.add(voice(123.0), 446_118_750, -15.0)
    val found = detector.detect(air.capture())
    assertEquals(listOf("Channel 4", "Channel 10"), found.map { it.name })
    assertEquals(listOf("88.5 Hz", "123.0 Hz"), found.map { it.facts["Privacy tone"] })
    assertEquals(-30.0, found[0].level.toDouble(), 1.0)
  }

  @Test
  fun readsTheColourCode() {
    val air = Air(446_100_000, TWO_WAY_RATE, 0.5)
    air.add(dmr(0xDFF57D75DF5D, 7), 446_106_250, -35.0)
    val found = detector.detect(air.capture()).single()
    assertEquals("Channel 9", found.name)
    assertEquals("Digital (DMR)", found.facts["Type"])
    assertEquals("Repeater", found.facts["Sent by"])
    assertEquals("7", found.facts["Colour code"])
  }

  @Test
  fun knowsDataAndWhistlesFromSpeech() {
    val air = Air(446_100_000, TWO_WAY_RATE, 0.5)
    air.add(dmr(0x123456789ABC, 7), 446_043_750, -30.0)
    air.add(transmitFm(DoubleArray(48_000), 48_000.0), 446_106_250, -30.0)
    val found = detector.detect(air.capture()).single()
    assertEquals("Channel 4", found.name)
    assertEquals("Digital, not DMR", found.facts["Type"])
    assertEquals(null, found.station)
  }

  @Test
  fun hearsNothingInEmptyAir() {
    assertEquals(0, detector.detect(Air(446_100_000, TWO_WAY_RATE, 0.5).capture()).size)
  }
}
