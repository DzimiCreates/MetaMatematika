package rs.metamatematika

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.activity.viewModels
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.meta.wearable.dat.core.Wearables
import com.meta.wearable.dat.core.types.Permission
import com.meta.wearable.dat.core.types.PermissionStatus
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class MainActivity : ComponentActivity() {

  private val vm: GlassesViewModel by viewModels()
  private var voice: VoiceTrigger? = null

  private val androidPermissions =
      registerForActivityResult(RequestMultiplePermissions()) { result ->
        if (result[Manifest.permission.BLUETOOTH_CONNECT] == true || hasPermission(Manifest.permission.BLUETOOTH_CONNECT)) {
          vm.initSdk()
        }
      }

  // Dozvole na naočarima se traže preko Meta AI aplikacije.
  private var permissionContinuation: CancellableContinuation<PermissionStatus>? = null
  private val permissionMutex = Mutex()
  private val wearablesPermission =
      registerForActivityResult(Wearables.RequestPermissionContract()) { result ->
        permissionContinuation?.resume(result.getOrDefault(PermissionStatus.Denied))
        permissionContinuation = null
      }

  private suspend fun requestWearablesPermission(permission: Permission): PermissionStatus =
      permissionMutex.withLock {
        suspendCancellableCoroutine { cont ->
          permissionContinuation = cont
          cont.invokeOnCancellation { permissionContinuation = null }
          wearablesPermission.launch(permission)
        }
      }

  private fun hasPermission(p: String) =
      ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    // Ekran ostaje uključen dok aplikacija radi, da sesija sa naočarima ne bi bila prekinuta.
    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    setContent {
      MaterialTheme(colorScheme = darkColorScheme()) {
        Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFF111418)) {
          Screen(
              vm = vm,
              onRegister = { Wearables.startRegistration(this) },
              onStart = { vm.startGlasses(::requestWearablesPermission) },
              onVoice = ::toggleVoice,
          )
        }
      }
    }
  }

  override fun onStart() {
    super.onStart()
    androidPermissions.launch(
        arrayOf(
            Manifest.permission.BLUETOOTH,
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.RECORD_AUDIO,
        )
    )
  }

  private fun toggleVoice(on: Boolean) {
    if (on) {
      if (!hasPermission(Manifest.permission.RECORD_AUDIO)) {
        androidPermissions.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
        return
      }
      val trigger =
          VoiceTrigger(
              this,
              onSolve = { vm.solve() },
              onRepeat = { vm.repeat() },
              onHeard = { vm.onHeard(it) },
          )
      if (!trigger.isAvailable) return
      voice = trigger
      trigger.start()
      vm.setVoice(true)
    } else {
      voice?.stop()
      voice = null
      vm.setVoice(false)
    }
  }

  override fun onDestroy() {
    voice?.stop()
    super.onDestroy()
  }
}

@Composable
private fun Screen(
    vm: GlassesViewModel,
    onRegister: () -> Unit,
    onStart: () -> Unit,
    onVoice: (Boolean) -> Unit,
) {
  val ui by vm.ui.collectAsStateWithLifecycle()
  var url by remember(ui.serverUrl) { mutableStateOf(ui.serverUrl) }
  var pw by remember(ui.password) { mutableStateOf(ui.password) }
  var showSettings by remember { mutableStateOf(ui.serverUrl.isBlank()) }

  Column(
      modifier =
          Modifier.fillMaxSize()
              .safeDrawingPadding()
              .verticalScroll(rememberScrollState())
              .padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Text("MetaMatematika", fontSize = 24.sp, fontWeight = FontWeight.Bold)

    // Podešavanja servera
    Card(Modifier.fillMaxWidth()) {
      Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text("Server", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
          OutlinedButton(onClick = { showSettings = !showSettings }) {
            Text(if (showSettings) "Sakrij" else "Izmeni")
          }
        }
        if (showSettings) {
          OutlinedTextField(
              value = url,
              onValueChange = { url = it },
              label = { Text("Adresa (npr. https://….up.railway.app)") },
              singleLine = true,
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
              modifier = Modifier.fillMaxWidth(),
          )
          OutlinedTextField(
              value = pw,
              onValueChange = { pw = it },
              label = { Text("Lozinka (APP_PASSWORD)") },
              singleLine = true,
              visualTransformation = PasswordVisualTransformation(),
              modifier = Modifier.fillMaxWidth(),
          )
          Button(onClick = { vm.saveSettings(url, pw); showSettings = false }) { Text("Sačuvaj") }
        } else {
          Text(ui.serverUrl.ifBlank { "nije podešen" }, color = Color(0xFF9AA4B2))
        }
      }
    }

    // Naočare
    Card(Modifier.fillMaxWidth()) {
      Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Naočare", fontWeight = FontWeight.SemiBold)
        Text(
            "Registracija: ${ui.registration}\n" +
                "Uređaj: ${ui.glassesName ?: "nije pronađen"}${if (ui.glassesConnected) " (povezan)" else ""}\n" +
                "Sesija: ${ui.sessionState}${if (ui.cameraReady) ", kamera radi" else ""}",
            color = Color(0xFF9AA4B2),
        )
        if (!ui.isRegistered) {
          Button(onClick = onRegister, enabled = ui.sdkReady) { Text("Poveži sa Meta AI aplikacijom") }
        } else if (ui.sessionState == "nije pokrenuto") {
          Button(onClick = onStart, modifier = Modifier.fillMaxWidth()) { Text("Pokreni naočare") }
        } else {
          OutlinedButton(onClick = { vm.stopGlasses() }) { Text("Zaustavi") }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text("Glasovna komanda \"reši\" / \"ponovi\"", modifier = Modifier.weight(1f))
          Switch(checked = ui.voiceOn, onCheckedChange = onVoice)
        }
        if (ui.lastHeard.isNotBlank()) Text("Čuo: ${ui.lastHeard}", color = Color(0xFF9AA4B2), fontSize = 13.sp)
        if (ui.lastInput.isNotBlank()) Text("Naočare: ${ui.lastInput}", color = Color(0xFF9AA4B2), fontSize = 13.sp)
      }
    }

    Button(
        onClick = { vm.solve() },
        enabled = ui.cameraReady && !ui.busy,
        modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
    ) {
      Text(if (ui.busy) "Rešavam…" else "Reši (slika sa naočara)", fontSize = 20.sp)
    }

    if (ui.status.isNotBlank()) {
      Text(ui.status, color = if (ui.isError) Color(0xFFFF6B6B) else Color(0xFF9AA4B2))
    }

    ui.result?.let { r ->
      Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Text(r.kratakOdgovor, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color(0xFF3ECF8E))
          if (r.zadatak.isNotBlank()) Text("Zadatak: ${r.zadatak}", color = Color(0xFF9AA4B2))
          if (r.postupak.isNotBlank()) Text(r.postupak, fontFamily = FontFamily.Monospace, fontSize = 16.sp)
          if (r.napomena.isNotBlank()) Text(r.napomena, color = Color(0xFF9AA4B2))
          OutlinedButton(onClick = { vm.repeat() }) { Text("Ponovi naglas") }
        }
      }
    }

    ui.lastPhoto?.let { bmp ->
      Text("Poslednja slika sa naočara:", color = Color(0xFF9AA4B2))
      Image(bitmap = bmp.asImageBitmap(), contentDescription = "Slika sa naočara", modifier = Modifier.fillMaxWidth())
    }
    Spacer(Modifier.height(24.dp))
  }
}
