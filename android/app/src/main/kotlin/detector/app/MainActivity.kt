package detector.app

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge

class MainActivity : ComponentActivity() {
  private val sources by lazy { listOf<Source>(RadioSource(this)) }

  override fun onCreate(state: Bundle?) {
    super.onCreate(state)
    enableEdgeToEdge()
    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    setContent { Screen(sources) }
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
