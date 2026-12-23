package detector

// Where to listen, for how long, and what to look for there. European frequencies.

private val pmr = TwoWay("PMR446", channelsFrom(446_006_250, 446_193_750, 12_500) {
  "Channel " + ((it - 446_006_250) / 12_500 + 1)
})

val STOPS = listOf(
  Stop(446_100_000, TWO_WAY_RATE, 402, 1.0, listOf(pmr)))

val GROUPS = STOPS.flatMap { it.detectors }.map { it.group }.distinct()
