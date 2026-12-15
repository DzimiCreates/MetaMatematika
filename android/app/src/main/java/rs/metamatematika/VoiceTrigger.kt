package rs.metamatematika

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log

/**
 * Stalno sluša i javlja kad čuje "reši" ili "ponovi". Koristi prepoznavanje govora na telefonu.
 * Mora se pozivati sa glavne niti.
 */
class VoiceTrigger(
    private val context: Context,
    private val onSolve: () -> Unit,
    private val onRepeat: () -> Unit,
    private val onHeard: (String) -> Unit,
) {
  private val handler = Handler(Looper.getMainLooper())
  private var recognizer: SpeechRecognizer? = null
  private var running = false

  /** Dok je true (npr. dok telefon govori), prepoznate reči se ignorišu. */
  var muted = false

  val isAvailable: Boolean
    get() = SpeechRecognizer.isRecognitionAvailable(context)

  fun start() {
    if (running) return
    running = true
    recognizer =
        SpeechRecognizer.createSpeechRecognizer(context).apply { setRecognitionListener(listener) }
    listen()
  }

  fun stop() {
    running = false
    handler.removeCallbacksAndMessages(null)
    recognizer?.destroy()
    recognizer = null
  }

  private fun listen() {
    if (!running) return
    val intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
          putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
          putExtra(RecognizerIntent.EXTRA_LANGUAGE, "sr-RS")
          putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
          putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        }
    runCatching { recognizer?.startListening(intent) }
        .onFailure { Log.w(TAG, "startListening failed", it) }
  }

  private fun restartSoon(delayMs: Long = 300) {
    if (!running) return
    handler.removeCallbacksAndMessages(null)
    handler.postDelayed({ listen() }, delayMs)
  }

  /** Da partial i konačan rezultat iste rečenice ne okinu dva puta. */
  private var firedThisUtterance = false

  private fun check(texts: List<String>) {
    if (firedThisUtterance || muted) return
    val joined = texts.joinToString(" ").lowercase()
    when {
      REPEAT.containsMatchIn(joined) -> {
        firedThisUtterance = true
        onHeard(texts.first())
        onRepeat()
      }
      SOLVE.containsMatchIn(joined) -> {
        firedThisUtterance = true
        onHeard(texts.first())
        onSolve()
      }
    }
  }

  private val listener =
      object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
          firedThisUtterance = false
        }

        override fun onBeginningOfSpeech() = Unit

        override fun onRmsChanged(rmsdB: Float) = Unit

        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEndOfSpeech() = Unit

        override fun onError(error: Int) {
          // NO_MATCH i SPEECH_TIMEOUT su normalni kad niko ne priča.
          val delay = if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) 1000L else 300L
          restartSoon(delay)
        }

        override fun onResults(results: Bundle?) {
          results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.let { check(it) }
          restartSoon()
        }

        override fun onPartialResults(partialResults: Bundle?) {
          partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.let { check(it) }
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
      }

  companion object {
    private const val TAG = "VoiceTrigger"
    private val SOLVE = Regex("""\b(re[sš]i|reši|реши|resi)\b""")
    private val REPEAT = Regex("""\b(ponovi|понови)\b""")
  }
}
