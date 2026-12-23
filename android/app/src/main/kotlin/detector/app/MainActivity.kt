package detector.app

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions

class MainActivity : ComponentActivity() {
  private val sources by lazy { listOf<Source>(RadioSource(this), WifiSource(this), BluetoothSource(this)) }
  private val permissions = registerForActivityResult(RequestMultiplePermissions()) {}

  override fun onCreate(state: Bundle?) {
    super.onCreate(state)
    enableEdgeToEdge()
    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    setContent { Screen(sources) }
    permissions.launch(sources.flatMap { it.permissions }.distinct().toTypedArray())
  }

  override fun onStart() {
    super.onStart()
    for (source in sources) source.start()
  }

  override fun onStop() {
    for (source in sources) source.stop()
    super.onStop()
  }
}
