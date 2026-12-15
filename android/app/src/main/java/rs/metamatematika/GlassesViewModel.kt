package rs.metamatematika

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.meta.wearable.dat.camera.Camera
import com.meta.wearable.dat.camera.addCamera
import com.meta.wearable.dat.camera.types.PhotoData
import com.meta.wearable.dat.camera.types.StreamConfiguration
import com.meta.wearable.dat.camera.types.StreamState
import com.meta.wearable.dat.camera.types.VideoQuality
import com.meta.wearable.dat.core.Wearables
import com.meta.wearable.dat.core.selectors.SpecificDeviceSelector
import com.meta.wearable.dat.core.session.DeviceSession
import com.meta.wearable.dat.core.session.DeviceSessionState
import com.meta.wearable.dat.core.types.LinkState
import com.meta.wearable.dat.core.types.Permission
import com.meta.wearable.dat.core.types.PermissionStatus
import com.meta.wearable.dat.core.types.RegistrationState
import com.meta.wearable.dat.inputs.addInputs
import com.meta.wearable.dat.inputs.types.CapturePressType
import com.meta.wearable.dat.inputs.types.InputEvent
import com.meta.wearable.dat.inputs.types.InputsConfiguration
import java.io.ByteArrayInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class UiState(
    val sdkReady: Boolean = false,
    val registration: String = "—",
    val isRegistered: Boolean = false,
    val glassesName: String? = null,
    val glassesConnected: Boolean = false,
    val sessionState: String = "nije pokrenuto",
    val cameraReady: Boolean = false,
    val busy: Boolean = false,
    val status: String = "",
    val isError: Boolean = false,
    val lastInput: String = "",
    val lastHeard: String = "",
    val voiceOn: Boolean = false,
    val result: SolveResult? = null,
    val lastPhoto: Bitmap? = null,
    val serverUrl: String = "",
    val password: String = "",
)

class GlassesViewModel(app: Application) : AndroidViewModel(app) {

  private val prefs = app.getSharedPreferences("mm", Context.MODE_PRIVATE)
  private val _ui =
      MutableStateFlow(
          UiState(
              serverUrl = prefs.getString("serverUrl", "") ?: "",
              password = prefs.getString("password", "") ?: "",
          )
      )
  val ui: StateFlow<UiState> = _ui.asStateFlow()

  val speaker = Speaker(app)
  private var lastSpoken = ""

  private var session: DeviceSession? = null
  private var camera: Camera? = null
  private var sessionJobs = mutableListOf<Job>()

  // ---------- Podešavanja ----------

  fun saveSettings(serverUrl: String, password: String) {
    prefs.edit().putString("serverUrl", serverUrl.trim()).putString("password", password).apply()
    _ui.update { it.copy(serverUrl = serverUrl.trim(), password = password) }
    setStatus("Sačuvano.")
  }

  // ---------- SDK ----------

  /** Poziva se kad su Android dozvole odobrene. */
  fun initSdk() {
    if (_ui.value.sdkReady) return
    Wearables.initialize(getApplication())
        .onSuccess {
          _ui.update { it.copy(sdkReady = true) }
          observeSdk()
        }
        .onFailure { error, _ -> setStatus("SDK nije pokrenut: ${error.description}", true) }
  }

  private fun observeSdk() {
    viewModelScope.launch {
      Wearables.registrationState.collect { state ->
        _ui.update {
          it.copy(registration = state.name, isRegistered = state == RegistrationState.REGISTERED)
        }
      }
    }
    viewModelScope.launch {
      Wearables.devices.collect { ids ->
        val devices = ids.mapNotNull { Wearables.devicesMetadata[it]?.value }
        val connected = devices.firstOrNull { it.linkState == LinkState.CONNECTED }
        val shown = connected ?: devices.firstOrNull()
        _ui.update {
          it.copy(
              glassesName = shown?.name?.ifBlank { "Meta naočare" },
              glassesConnected = connected != null,
          )
        }
      }
    }
  }

  // ---------- Sesija sa naočarima ----------

  /**
   * Pokreće sesiju, traži dozvolu za kameru (preko Meta AI aplikacije), uključuje kameru i dugmad
   * na naočarima.
   */
  fun startGlasses(requestPermission: suspend (Permission) -> PermissionStatus) {
    if (session != null) return
    val deviceId =
        Wearables.devices.value.firstOrNull { id ->
          Wearables.devicesMetadata[id]?.value?.linkState == LinkState.CONNECTED
        } ?: Wearables.devices.value.firstOrNull()
    if (deviceId == null) {
      setStatus("Naočare nisu pronađene. Uključi ih i proveri da su povezane u Meta AI aplikaciji.", true)
      return
    }

    viewModelScope.launch {
      // Dozvola za kameru na naočarima
      var status: PermissionStatus = PermissionStatus.Denied
      Wearables.checkPermissionStatus(Permission.CAMERA)
          .onSuccess { status = it }
          .onFailure { error, _ -> Log.w(TAG, "checkPermission: ${error.description}") }
      if (status != PermissionStatus.Granted) {
        status = requestPermission(Permission.CAMERA)
      }
      if (status != PermissionStatus.Granted) {
        setStatus("Kamera na naočarima nije dozvoljena.", true)
        return@launch
      }

      Wearables.createSession(SpecificDeviceSelector(deviceId))
          .onSuccess { created ->
            session = created
            observeSession(created)
            created.start()
          }
          .onFailure { error, _ -> setStatus("Sesija nije pokrenuta: ${error.description}", true) }
    }
  }

  private fun observeSession(s: DeviceSession) {
    sessionJobs +=
        viewModelScope.launch {
          s.errors.collect { error -> setStatus("Greška naočara: ${error.description}", true) }
        }
    sessionJobs +=
        viewModelScope.launch {
          var attached = false
          s.state.collect { state ->
            _ui.update { it.copy(sessionState = state.name) }
            when (state) {
              DeviceSessionState.STARTED ->
                  if (!attached) {
                    attached = true
                    attachCamera(s)
                    attachInputs(s)
                  }
              DeviceSessionState.STOPPED -> cleanupSession()
              else -> Unit
            }
          }
        }
  }

  private fun attachCamera(s: DeviceSession) {
    // Tok slike drži kameru otvorenom; same frejmove ne koristimo, nego slikamo kad treba.
    s.addCamera(StreamConfiguration(videoQuality = VideoQuality.LOW, frameRate = 7))
        .onSuccess { cam ->
          camera = cam
          sessionJobs +=
              viewModelScope.launch {
                cam.stream.state.collect { st ->
                  val ready = st == StreamState.STREAMING
                  _ui.update { it.copy(cameraReady = ready) }
                  if (ready) {
                    setStatus("Spremno. Reci \"reši\" ili pritisni dugme na naočarima.")
                    speak("Spremno.")
                  }
                }
              }
          sessionJobs +=
              viewModelScope.launch {
                cam.stream.errorStream.collect { e -> setStatus("Kamera: ${e.description}", true) }
              }
          cam.stream.start().onFailure { e, _ -> setStatus("Kamera nije pokrenuta: ${e.description}", true) }
        }
        .onFailure { e, _ -> setStatus("Kamera nije dodata: ${e.description}", true) }
  }

  /**
   * Dugmad i dodir na naočarima (eksperimentalno u SDK-u). Ako ne radi, aplikacija i dalje radi
   * na glasovnu komandu i dugme na telefonu.
   */
  private fun attachInputs(s: DeviceSession) {
    s.addInputs(InputsConfiguration(consumeBack = false))
        .onSuccess { inputs ->
          sessionJobs +=
              viewModelScope.launch {
                inputs.events.collect { event ->
                  _ui.update { it.copy(lastInput = event.toString()) }
                  when (event) {
                    is InputEvent.Capture ->
                        if (event.pressType == CapturePressType.SHORT_PRESS) solve()
                    is InputEvent.Select -> solve()
                    else -> Unit
                  }
                }
              }
        }
        .onFailure { e, _ ->
          Log.w(TAG, "Inputs: ${e.description}")
          _ui.update { it.copy(lastInput = "dugmad nisu dostupna: ${e.description}") }
        }
  }

  fun stopGlasses() {
    session?.stop()
    cleanupSession()
  }

  private fun cleanupSession() {
    sessionJobs.forEach { it.cancel() }
    sessionJobs.clear()
    runCatching { camera?.close() }
    camera = null
    session = null
    _ui.update { it.copy(cameraReady = false, sessionState = "nije pokrenuto") }
  }

  // ---------- Rešavanje ----------

  fun solve() {
    val cam = camera
    if (_ui.value.busy) return
    if (cam == null || !_ui.value.cameraReady) {
      speak("Naočare nisu spremne.")
      setStatus("Kamera naočara nije spremna.", true)
      return
    }
    _ui.update { it.copy(busy = true) }
    setStatus("Slikam…")
    speak("Rešavam.")
    viewModelScope.launch {
      try {
        val photo =
            withTimeoutOrNull(20_000) {
              var data: PhotoData? = null
              cam.stream
                  .capturePhoto()
                  .onSuccess { data = it }
                  .onFailure { e, _ -> setStatus("Slikanje nije uspelo: ${e.description}", true) }
              data
            }
        if (photo == null) {
          speak("Slikanje nije uspelo.")
          return@launch
        }
        val bitmap = withContext(Dispatchers.Default) { decodePhoto(photo) }
        if (bitmap == null) {
          speak("Slikanje nije uspelo.")
          setStatus("Slika nije mogla da se pročita.", true)
          return@launch
        }
        _ui.update { it.copy(lastPhoto = bitmap) }
        setStatus("Šaljem zadatak…")
        val jpeg = withContext(Dispatchers.Default) { SolverClient.toJpeg(bitmap) }
        val result = SolverClient.solve(_ui.value.serverUrl, _ui.value.password, jpeg)
        _ui.update { it.copy(result = result) }
        speak(result.kratakOdgovor)
        setStatus(
            if (result.procitano) "Gotovo za ${"%.1f".format(result.ms / 1000.0)} s."
            else "Zadatak nije pročitan.",
            !result.procitano,
        )
      } catch (e: SolveException) {
        setStatus(e.message ?: "Greška.", true)
        speak("Greška. ${e.message ?: ""}")
      } catch (e: java.io.IOException) {
        setStatus("Nema veze sa serverom: ${e.message}", true)
        speak("Nema veze sa serverom.")
      } finally {
        _ui.update { it.copy(busy = false) }
      }
    }
  }

  fun repeat() = speak(lastSpoken)

  fun setVoice(on: Boolean) = _ui.update { it.copy(voiceOn = on) }

  fun onHeard(text: String) = _ui.update { it.copy(lastHeard = text) }

  private fun speak(text: String) {
    if (text != "Rešavam." && text != "Spremno.") lastSpoken = text
    speaker.speak(text)
  }

  private fun setStatus(msg: String, isError: Boolean = false) =
      _ui.update { it.copy(status = msg, isError = isError) }

  override fun onCleared() {
    stopGlasses()
    speaker.shutdown()
  }

  // ---------- Dekodiranje slike ----------

  private fun decodePhoto(photo: PhotoData): Bitmap? =
      when (photo) {
        is PhotoData.Bitmap -> photo.bitmap
        is PhotoData.HEIC -> {
          val buffer = photo.data.duplicate().apply { rewind() }
          val bytes = ByteArray(buffer.remaining())
          buffer.get(bytes)
          val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
          if (bmp == null) null else rotateByExif(bmp, bytes)
        }
      }

  private fun rotateByExif(bitmap: Bitmap, bytes: ByteArray): Bitmap {
    val orientation =
        runCatching {
              ByteArrayInputStream(bytes).use {
                ExifInterface(it)
                    .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
              }
            }
            .getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    val degrees =
        when (orientation) {
          ExifInterface.ORIENTATION_ROTATE_90 -> 90f
          ExifInterface.ORIENTATION_ROTATE_180 -> 180f
          ExifInterface.ORIENTATION_ROTATE_270 -> 270f
          else -> return bitmap
        }
    val m = Matrix().apply { postRotate(degrees) }
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, m, true)
  }

  companion object {
    private const val TAG = "MetaMatematika"
  }
}
