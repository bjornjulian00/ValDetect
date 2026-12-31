package nl.valdetect

import android.app.Activity
import androidx.compose.runtime.*
import java.util.concurrent.Executors

const val SECOND = 1000L

// The cards at the top of a tab: a switch, or something to know, with a button if there is something to do about it.
class Toggle(val name: String, val isOn: Boolean, val flip: () -> Unit)
class Note(val text: String, val end: String, val press: (() -> Unit)? = null)  // The end is a button if it can be pressed

// Something to do with a device. Those with a warning ask first.
class Action(val name: String, val warning: String? = null, val press: () -> Unit)

enum class Order(val label: String) { STRENGTH("Signal strength"), KIND("Kind"), NAME("Name"), ATTENTION("Needs attention") }

// A radio and what it hears. Each one is a tab, and only the one on the screen is listening.
abstract class Source(val name: String, val unit: String, val groups: Collection<String>, order: Order) {
  val devices = Devices()
  var order by mutableStateOf(order)
  var picked by mutableStateOf("")  // The one group to show, or empty for all of them
  var paused by mutableStateOf<List<Device>?>(null)  // What the list showed when it was paused
  var playing by mutableStateOf<Station?>(null)
  var opened by mutableStateOf("")  // The one device to show everything about
    private set
  @Volatile protected var activity: Activity? = null  // Only while this is the tab on the screen
    private set
  protected val isOnScreen get() = activity != null
  private val worker = Executors.newSingleThreadExecutor()

  open val switches = emptyList<Toggle>()
  abstract val notes: List<Note>
  open val busyWith: String? = null
  open fun actionsFor(device: Device) = emptyList<Action>()

  open fun start(activity: Activity) {
    this.activity = activity
    worker.execute {
      while (isOnScreen) {
        listen()
        if (isOnScreen) Thread.sleep(SECOND)
      }
      rest()
    }
  }

  open fun stop() {
    activity = null
  }

  open fun end() {}  // The app closes
  protected abstract fun listen()  // Called every second
  protected open fun rest() {}

  fun open(id: String) {
    playing = null
    opened = id
  }

  fun sorted(devices: List<Device>) = when (order) {
    Order.STRENGTH -> devices.sortedByDescending { it.level }
    Order.KIND -> devices.sortedByDescending { it.level }.sortedBy { groups.indexOf(it.group) }
    Order.NAME -> devices.sortedBy { it.name.lowercase() }
    Order.ATTENTION -> devices.sortedByDescending { it.level }.sortedByDescending { needsAttention(it) }
  }
}
