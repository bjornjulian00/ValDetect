package nl.valdetect

import androidx.compose.runtime.*

const val LEVELS_KEPT = 120  // One for each second
const val STEADY_MILLIS = 3 * SECOND
const val LETTERS_KEPT = 100
const val DEVICES_KEPT = 2_000

// Can hide text or turn it around, so none of it gets through from strangers.
private val TRICKS = setOf(CharCategory.CONTROL, CharCategory.FORMAT, CharCategory.LINE_SEPARATOR, CharCategory.PARAGRAPH_SEPARATOR,
  CharCategory.PRIVATE_USE, CharCategory.UNASSIGNED)

fun readable(text: String?) = text.orEmpty().filter { it.category !in TRICKS }.trim().take(LETTERS_KEPT)

// One thing heard once. The key is the same every time that thing is heard, and stands in for a name it did not give.
// Facts it did not give are left out.
class Sighting(val key: String, name: String, val level: Int, facts: Map<String, String?> = emptyMap(),
  val station: Station? = null) {  // The station is for what can be listened to
  val name = readable(name).ifEmpty { key }
  val facts = facts.mapValues { readable(it.value) }.filterValues { it != "" }
}

class Level(val time: Long, val level: Int)

// The same thing, with everything it gave away since it was first heard, and the stop where the dongle last heard it.
class Device(val id: String, val group: String, val latest: Sighting, before: Device?, val stop: Stop?) {
  val name: String = if (latest.name == latest.key && before != null) before.name else latest.name
  // What it was doing may be over by now
  private val heard: Map<String, String> = (before?.heard.orEmpty() + latest.facts).filterKeys { it != "Activity" || it in latest.facts }
  var learned: Map<String, String> by mutableStateOf(before?.learned.orEmpty())  // By connecting to it
  val facts: Map<String, String> get() = heard + learned
  val best: Int = maxOf(latest.level, before?.best ?: latest.level)
  val times: Int = 1 + (before?.times ?: 0)
  val lastHeard = clock()
  val firstHeard: Long = before?.firstHeard ?: lastHeard
  val levels: List<Level> = withLatest(before?.levels.orEmpty())
  val level = levels.filter { lastHeard - it.time < STEADY_MILLIS }.maxOf { it.level }

  // Only the strongest of every second, as a level jumps around a lot.
  private fun withLatest(levels: List<Level>): List<Level> {
    val last = levels.lastOrNull()?.takeIf { lastHeard - it.time < SECOND }
    if (last == null) return (levels + Level(lastHeard, latest.level)).takeLast(LEVELS_KEPT)
    return if (last.level >= latest.level) levels else levels.dropLast(1) + Level(last.time, latest.level)
  }
}

// Drops what was used longest ago once it is full, so that nobody can fill the memory with made up devices.
class Recent<K, V>(private val most: Int) : LinkedHashMap<K, V>(16, 0.75f, true) {
  override fun removeEldestEntry(eldest: Map.Entry<K, V>) = size > most
}

// Everything heard lately. The radios write to it while the screen reads it.
class Devices {
  private val table = Recent<String, Device>(DEVICES_KEPT)

  @Synchronized
  fun hear(group: String, sighting: Sighting, id: String = sighting.key, stop: Stop? = null) {
    table[id] = Device(id, group, sighting, table[id], stop)
  }

  @Synchronized
  fun learn(id: String, facts: Map<String, String>) {
    table[id]?.let { it.learned += facts }
  }

  @Synchronized
  fun forgetBefore(time: Long, except: String = "") {
    table.values.removeAll { it.lastHeard < time && it.id != except }
  }

  @Synchronized
  fun all() = table.values.toList()
}

fun clock() = System.nanoTime() / 1_000_000  // Milliseconds, and never jumps
