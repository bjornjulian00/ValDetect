package detector

const val LEVELS_KEPT = 40

// One thing heard once. The key is the same every time that thing is heard.
class Sighting(val key: String, val name: String, val where: String, val level: Int) {
  val facts = LinkedHashMap<String, String>()
  var station: Station? = null  // Set if it can be listened to
}

data class Device(
  val group: String,
  val key: String,
  val name: String,
  val where: String,
  val level: Int,
  val best: Int,
  val worst: Int,
  val times: Int,
  val firstHeard: Long,
  val lastHeard: Long,
  val facts: Map<String, String>,
  val station: Station?,
  val levels: List<Int>)  // The latest few

// Everything heard lately. The radios write to it while the screen reads it.
class Devices {
  private val table = LinkedHashMap<String, Device>()

  @Synchronized
  fun hear(group: String, sighting: Sighting) {
    val id = group + "/" + sighting.key
    val now = clock()
    val old = table[id]
    if (old == null) {
      table[id] = Device(group, sighting.key, sighting.name, sighting.where, sighting.level, sighting.level,
        sighting.level, 1, now, now, sighting.facts, sighting.station, listOf(sighting.level))
      return
    }
    table[id] = old.copy(
      name = sighting.name,
      where = sighting.where,
      level = sighting.level,
      best = maxOf(old.best, sighting.level),
      worst = minOf(old.worst, sighting.level),
      times = old.times + 1,
      lastHeard = now,
      facts = old.facts + sighting.facts,
      station = sighting.station,
      levels = (old.levels + sighting.level).takeLast(LEVELS_KEPT))
  }

  @Synchronized
  fun forgetBefore(time: Long) {
    table.values.removeAll { it.lastHeard < time }
  }

  @Synchronized
  fun all(): List<Device> {
    return table.values.toList()
  }
}

// Milliseconds, on a clock that never jumps.
fun clock(): Long {
  return System.nanoTime() / 1_000_000
}
