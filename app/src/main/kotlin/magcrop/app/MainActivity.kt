package magcrop.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat

private val Colors = darkColorScheme(
    primary = Color(0xFFFF6B5E),
    onPrimary = Color(0xFF2B0503),
    secondaryContainer = Color(0xFF5A2A26),
    onSecondaryContainer = Color(0xFFFFDAD5),
    background = Color(0xFF111315),
    surface = Color(0xFF111315),
    onBackground = Color(0xFFE6E8EA),
    onSurface = Color(0xFFE6E8EA),
)

class MainActivity : ComponentActivity() {
    private val model: CropViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        if (savedInstanceState == null) openShared(intent)
        setContent { MaterialTheme(colorScheme = Colors) { App(model) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openShared(intent)
    }

    private fun openShared(intent: Intent) {
        val stream = Intent.EXTRA_STREAM
        val uris = when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, stream, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, stream, Uri::class.java)
            else -> null
        }
        model.open(uris.orEmpty())
    }
}

@Composable
private fun App(model: CropViewModel) {
    val snackbar = remember { SnackbarHostState() }
    val resources = LocalResources.current
    LaunchedEffect(model.notice) {
        val notice = model.notice ?: return@LaunchedEffect
        val action = notice.result?.let { resources.getString(R.string.delete_result) }
        val answer = snackbar.showSnackbar(resources.getString(notice.text, notice.count), action, duration = SnackbarDuration.Long)
        model.notice = null
        if (answer == SnackbarResult.ActionPerformed) notice.result?.let(model::deleteResult)
    }
    Scaffold(snackbarHost = { SnackbarHost(snackbar, Modifier.padding(bottom = 120.dp)) }) { insets ->
        val inner = Modifier.padding(insets)
        BackHandler(enabled = model.screen != Screen.Start, onBack = model::back)
        when (val screen = model.screen) {
            Screen.Start -> StartScreen(model::open, inner)
            Screen.Loading -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
            is Screen.Editing -> EditorScreen(screen.editor, model.saving, model::back, model::select, model::export, inner)
            is Screen.Exporting -> ExportingScreen(screen, model::cancelExport, inner)
            is Screen.Finished -> FinishedScreen(screen.session, model::continueRest, model::deleteAndRedo, model::back, inner)
        }
    }
}

@Composable
private fun StartScreen(onPicked: (List<Uri>) -> Unit, modifier: Modifier = Modifier) {
    val picker = rememberLauncherForActivityResult(PickMultipleVisualMedia(), onPicked)
    Column(modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.displaySmall)
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.tagline),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(32.dp))
        Button(onClick = { picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }) {
            Text(stringResource(R.string.pick))
        }
    }
}
