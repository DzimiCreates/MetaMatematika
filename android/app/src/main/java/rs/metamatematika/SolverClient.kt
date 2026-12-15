package rs.metamatematika

import android.graphics.Bitmap
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Odgovor servera (polja su ista kao u server.js). */
data class SolveResult(
    val procitano: Boolean,
    val zadatak: String,
    val kratakOdgovor: String,
    val postupak: String,
    val napomena: String,
    val ms: Long,
)

class SolveException(message: String) : Exception(message)

/** Šalje sliku na MetaMatematika server (POST /api/solve) i vraća rešenje. */
object SolverClient {

  private const val MAX_SIDE = 1568

  /** Smanjuje sliku na najviše 1568 px po dužoj strani i pravi JPEG. */
  fun toJpeg(bitmap: Bitmap): ByteArray {
    val scale = minOf(1f, MAX_SIDE.toFloat() / maxOf(bitmap.width, bitmap.height))
    val scaled =
        if (scale < 1f) {
          Bitmap.createScaledBitmap(
              bitmap,
              (bitmap.width * scale).toInt(),
              (bitmap.height * scale).toInt(),
              true,
          )
        } else {
          bitmap
        }
    val out = ByteArrayOutputStream()
    scaled.compress(Bitmap.CompressFormat.JPEG, 85, out)
    return out.toByteArray()
  }

  suspend fun solve(serverUrl: String, password: String, jpeg: ByteArray): SolveResult =
      withContext(Dispatchers.IO) {
        val base = serverUrl.trim().trimEnd('/')
        if (!base.startsWith("http")) throw SolveException("Adresa servera nije podešena.")

        val body =
            JSONObject()
                .put("image", Base64.encodeToString(jpeg, Base64.NO_WRAP))
                .put("mediaType", "image/jpeg")
                .toString()

        val conn = URL("$base/api/solve").openConnection() as HttpURLConnection
        try {
          conn.requestMethod = "POST"
          conn.connectTimeout = 15_000
          conn.readTimeout = 120_000
          conn.doOutput = true
          conn.setRequestProperty("Content-Type", "application/json")
          conn.setRequestProperty("x-app-password", password)
          conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }

          val code = conn.responseCode
          val stream = if (code in 200..299) conn.inputStream else conn.errorStream
          val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
          val json = runCatching { JSONObject(text) }.getOrNull()

          if (code !in 200..299) {
            throw SolveException(json?.optString("error")?.ifBlank { null } ?: "Greška servera ($code).")
          }
          if (json == null) throw SolveException("Neispravan odgovor servera.")

          SolveResult(
              procitano = json.optBoolean("procitano", false),
              zadatak = json.optString("zadatak"),
              kratakOdgovor = json.optString("kratak_odgovor"),
              postupak = json.optString("postupak"),
              napomena = json.optString("napomena"),
              ms = json.optLong("ms"),
          )
        } finally {
          conn.disconnect()
        }
      }
}
