package detector

import java.util.Random
import kotlin.math.*
import kotlin.test.*

class VoiceTest {
  private val pmr = TwoWay("PMR446", channelsFrom(446_006_250, 446_193_750, 12_500) { "Channel ${(it - 446_006_250) / 12_500 + 1}" })

  private fun voice(tone: Double) = transmitFm(DoubleArray(48_000) {
    1500 * sin(2 * PI * 700 * it / 48_000) * sin(2 * PI * 3 * it / 48_000) + 400 * sin(2 * PI * tone * it / 48_000)
  }, 48_000.0)

  private fun dmr(sync: Long, colour: Int): Wave {
    val slot = bitsOf(golay(colour * 16 + 9).toLong(), 20)
    val bits = (0L until 12L).flatMap { burst ->
      (randomBits(98, burst) + slot.copyOf(10) + bitsOf(sync, 48) + slot.copyOfRange(10, 20) + randomBits(122, burst + 100)).toList()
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
    val found = pmr.detect(air.capture())
    assertEquals(listOf("Channel 4", "Channel 10"), found.map { it.name })
    assertEquals(listOf("88.5 Hz", "123.0 Hz"), found.map { it.facts["Privacy tone"] })
    assertEquals(-30.0, found[0].level.toDouble(), 1.0)
  }

  @Test
  fun readsTheColourCode() {
    val air = Air(446_100_000, TWO_WAY_RATE, 0.5)
    air.add(dmr(0xDFF57D75DF5D, 7), 446_106_250, -35.0)
    val found = pmr.detect(air.capture()).single()
    assertEquals("Channel 9", found.name)
    assertEquals(mapOf("Type" to "Digital (DMR)", "Sender" to "Repeater", "Colour code" to "7"), found.facts)
  }

  @Test
  fun knowsDataAndWhistlesFromSpeech() {
    val air = Air(446_100_000, TWO_WAY_RATE, 0.5)
    air.add(dmr(0x123456789ABC, 7), 446_043_750, -30.0)
    air.add(transmitFm(DoubleArray(48_000), 48_000.0), 446_106_250, -30.0)
    val found = pmr.detect(air.capture()).single()
    assertEquals("Channel 4", found.name)
    assertEquals("Other digital", found.facts["Type"])
    assertNull(found.station)
  }

  @Test
  fun findsATowerButNotAWhistle() {
    val voice = Wave(FloatArray(24_000) { (1 + 0.6 * sin(2 * PI * 800 * it / 48_000)).toFloat() }, FloatArray(24_000), 48_000.0)
    val quiet = Wave(FloatArray(24_000) { 1f }, FloatArray(24_000), 48_000.0)
    val air = Air(118_900_000, TWO_WAY_RATE, 0.25)
    air.add(voice, 118_100_000, -35.0)
    air.add(quiet, 119_708_333, -30.0)
    assertEquals("118.100", Airband("Airband", airbandChannels()).detect(air.capture()).single().name)
  }

  // Noise with a steep side, like the top half of a television channel.
  private fun television(): Wave {
    val random = Random(2)
    val i = FloatArray(1 shl 17) { if (it < 1 shl 16) random.nextGaussian().toFloat() / 256 else 0f }
    val q = FloatArray(i.size) { if (it < 1 shl 16) random.nextGaussian().toFloat() / 256 else 0f }
    Fourier(i.size).forward(i, q)
    return Wave(i, q, 2_304_000.0)
  }

  @Test
  fun findsMicrophonesBesideTelevision() {
    val talking = transmitFm(DoubleArray(48_000) {
      12_000 * sin(2 * PI * 300 * it / 480_000) * sin(2 * PI * 7 * it / 480_000) + 2_500 * sin(2 * PI * 32_768 * it / 480_000)
    }, 480_000.0)
    val bits = randomBits(16_000, 5)
    fun half(from: Int) = shape(DoubleArray(8_000) { 1.4 * bits[2 * it + from] - 0.7 }, 4, rootCosine(0.25, 4, 12)).map { it.toFloat() }.toFloatArray()
    val air = Air(519_000_000, TWO_WAY_RATE, 0.04)
    air.add(television(), 519_000_000, -20.0)
    air.add(talking, 519_300_000, -30.0)
    air.add(Wave(half(0), half(1), 640_000.0), 519_675_000, -30.0)
    air.add(transmitFm(DoubleArray(48_000), 480_000.0), 519_900_000, -30.0)
    val found = Microphones("Microphones").detect(air.capture())
    assertEquals(listOf("519.3 MHz", "519.675 MHz"), found.map { it.where })
    assertEquals(listOf(mapOf("Type" to "Analogue FM", "Pilot tone" to "33 kHz", "Encryption" to "None"), mapOf("Type" to "Digital")), found.map { it.facts })
  }

  // Plays a 1 kHz note in ten pieces and measures how much of what comes out is that note.
  private fun purity(sound: Sound, signal: Wave): Double {
    val air = Air(100_000_000, PLAY_RATE, 1.0)
    air.add(signal, 100_000_000, -20.0)
    val wave = air.capture().wave
    val player = Player(Station(100_000_000, sound))
    val heard = (0 until 10).flatMap { player.soundOf(Capture(wave.part(it * 24_000, (it + 1) * 24_000), 100_000_000, 0)).toList() }
    assertTrue(heard.size > 47_000)
    return toneShare(FloatArray(40_000) { heard[it + 4_000].toFloat() }, 1_000.0, 48_000.0)
  }

  private fun note(shift: Double) = transmitFm(DoubleArray(240_100) { shift * sin(2 * PI * 1_000 * it / 240_000) }, 240_000.0)

  @Test
  fun playsWithoutGaps() {
    assertTrue(purity(Sound.WIDE_FM, note(50_000.0)) > 0.98)
    assertTrue(purity(Sound.MICROPHONE, note(20_000.0)) > 0.98)
    assertTrue(purity(Sound.NARROW_FM, note(2_000.0)) > 0.98)
    val pilot = Wave(FloatArray(240_100) { (0.7 + 0.3 * sin(2 * PI * 1_000 * it / 240_000)).toFloat() }, FloatArray(240_100), 240_000.0)
    assertTrue(purity(Sound.AM, pilot) > 0.98)
  }

  @Test
  fun staysSilentWithoutASignal() {
    val capture = Air(446_006_250, PLAY_RATE, 0.1).capture()
    for (sound in listOf(Sound.NARROW_FM, Sound.MICROPHONE)) {
      assertTrue(Player(Station(446_006_250, sound)).soundOf(capture).all { it == 0.toShort() })
    }
  }
}
