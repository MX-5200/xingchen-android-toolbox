package app.xingchen.toolbox

import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.xingchen.toolbox.ui.XingchenApp

class MainActivity : ComponentActivity() {
    private var requestedToolId by androidx.compose.runtime.mutableStateOf<String?>(null)
    private var requestRevision by androidx.compose.runtime.mutableLongStateOf(0L)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedToolId = savedInstanceState?.getString("requested_tool_id") ?: intent.getStringExtra("tool_id")
        enableEdgeToEdge()
        setContent { XingchenApp(requestedToolId, requestRevision) }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        val toolId = intent.getStringExtra("tool_id") ?: return
        setIntent(intent)
        requestedToolId = toolId
        requestRevision++
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("requested_tool_id", requestedToolId)
        super.onSaveInstanceState(outState)
    }
}
