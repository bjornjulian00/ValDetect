package detector

// Where to listen in Europe, for how long, and what for. Gains are in tenths of a dB.

const val SHORT_RANGE_RATE = 2_000_000

private val airband = Airband("Airband", airbandChannels())
private val aircraft = Aircraft("Aircraft")
private val ships = Ships("Ships")
private val marine = TwoWay("Marine radio", marineChannels())
private val tetra = Tetra("TETRA", channelsFrom(390_012_500, 394_987_500, 25_000, ::megahertz) +
  channelsFrom(420_012_500, 429_987_500, 25_000, ::megahertz))
private val pmr = TwoWay("PMR446", channelsFrom(446_006_250, 446_193_750, 12_500) { "Channel " + ((it - 446_006_250) / 12_500 + 1) })
private val business = TwoWay("Business radio", channelsFrom(450_000_000, 470_000_000, 12_500, ::megahertz))
private val lora = Lora("LoRa", listOf(
  LoraChannel(433_175_000, 125_000), LoraChannel(433_375_000, 125_000), LoraChannel(433_575_000, 125_000),
  LoraChannel(868_100_000, 125_000), LoraChannel(868_300_000, 125_000), LoraChannel(868_500_000, 125_000),
  LoraChannel(869_525_000, 125_000), LoraChannel(869_525_000, 250_000)))
private val meters = Meters("Smart meters")
private val smartHome = SmartHome("Z-Wave")
private val remotes = Bursts("Remotes and sensors", listOf(433_070_000..434_790_000, 868_000_000..869_800_000),
  leaveOut = listOf(868_380_000..868_440_000, 868_850_000..869_050_000))
private val masts4G = Masts4G("4G masts")
private val masts2G = Masts2G("2G masts", gsmChannels())
private val broadcast = Broadcast("FM radio", channelsFrom(87_500_000, 108_000_000, 100_000, ::megahertz))

val STOPS =
  listOf(
    Stop(1_090_000_000, ADSB_RATE, 496, 1.0, listOf(aircraft)),
    Stop(156_750_000, TWO_WAY_RATE, 402, 0.5, listOf(marine)),
    Stop(161_300_000, TWO_WAY_RATE, 402, 2.0, listOf(marine, ships)),
    Stop(446_100_000, TWO_WAY_RATE, 402, 1.0, listOf(pmr)),
    Stop(433_920_000, SHORT_RANGE_RATE, 328, 2.0, listOf(remotes, lora)),
    Stop(868_950_000, SHORT_RANGE_RATE, 328, 3.0, listOf(meters, smartHome, lora, remotes))) +
  sweep(391_000_000, 394_500_000, TETRA_RATE, 402, 1.1, tetra) +
  sweep(421_000_000, 429_000_000, TETRA_RATE, 402, 1.1, tetra) +
  sweep(451_000_000, 469_000_000, TWO_WAY_RATE, 402, 0.4, business) +
  sweep(119_000_000, 136_000_000, TWO_WAY_RATE, 402, 0.25, airband) +
  sweep(922_000_000, 959_000_000, GSM_RATE, 297, 0.12, masts2G) +
  sweep(758_600_000, 787_400_000, LTE_RATE, 297, 0.026, masts4G, 1_300_000) +
  sweep(791_600_000, 820_400_000, LTE_RATE, 297, 0.026, masts4G, 1_300_000) +
  sweep(925_600_000, 959_400_000, LTE_RATE, 297, 0.026, masts4G, 1_300_000) +
  sweep(88_500_000, 107_000_000, FM_RATE, 166, 1.0, broadcast)

val GROUPS = listOf(aircraft, airband, ships, marine, tetra, pmr, business, lora, meters, smartHome, remotes, masts4G, masts2G,
  broadcast).map { it.group }

private fun sweep(first: Int, last: Int, rate: Int, gain: Int, seconds: Double, detector: Detector, step: Int = 2_000_000): List<Stop> {
  return (first until last + step step step).map { Stop(minOf(it, last), rate, gain, seconds, listOf(detector)) }
}

// Channels 1 to 28 and 60 to 88. Some have a second frequency for the shore, 4.6 MHz up.
private fun marineChannels(): List<Channel> {
  val ships = channelsFrom(156_050_000, 157_425_000, 25_000) { "Channel ${marineNumber(it)}" }
  val shore = channelsFrom(160_650_000, 161_950_000, 25_000) { "Channel ${marineNumber(it - 4_600_000)} shore" }
  return ships + shore
}

private fun marineNumber(hz: Int): Int {
  val step = (hz - 156_050_000) / 50_000
  return if ((hz - 156_050_000) % 50_000 == 0) step + 1 else step + 61
}
