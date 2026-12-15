package rs.metamatematika

import android.content.Context
import android.speech.tts.TextToSpeech
import android.util.Log
import java.util.Locale

/**
 * Izgovara tekst. Zvuk ide na trenutni audio izlaz telefona: kad su naočare povezane preko
 * Bluetooth-a, čuje se u zvučnicima naočara.
 */
class Speaker(context: Context) : TextToSpeech.OnInitListener {

  private val tts = TextToSpeech(context.applicationContext, this)
  private var ready = false
  private var pending: String? = null

  var languageInfo: String = "…"
    private set

  override fun onInit(status: Int) {
    if (status != TextToSpeech.SUCCESS) {
      languageInfo = "glas nije dostupan"
      return
    }
    // Srpski ako postoji, pa hrvatski (sličan izgovor), pa podrazumevani jezik telefona.
    val candidates = listOf(Locale.forLanguageTag("sr-Latn-RS"), Locale.forLanguageTag("sr-RS"), Locale.forLanguageTag("hr-HR"))
    val chosen =
        candidates.firstOrNull {
          val r = tts.isLanguageAvailable(it)
          r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED
        }
    if (chosen != null) {
      tts.language = chosen
      languageInfo = chosen.toLanguageTag()
    } else {
      languageInfo = "srpski glas nije instaliran"
    }
    ready = true
    pending?.let { speak(it) }
    pending = null
  }

  fun speak(text: String) {
    if (text.isBlank()) return
    if (!ready) {
      pending = text
      return
    }
    val r = tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "mm-${System.nanoTime()}")
    if (r != TextToSpeech.SUCCESS) Log.w("Speaker", "speak failed: $r")
  }

  fun isSpeaking(): Boolean = ready && tts.isSpeaking

  fun shutdown() {
    tts.stop()
    tts.shutdown()
  }
}
