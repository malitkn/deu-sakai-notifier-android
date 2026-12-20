package tr.edu.deu.sakainotifier.data.captcha

import android.graphics.Bitmap
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class CaptchaOcrReader {

    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    suspend fun readCaptcha(imageBytes: ByteArray): String = withContext(Dispatchers.Default) {
        val processed = try {
            CaptchaImagePreprocessor.preprocess(imageBytes)
        } catch (_: Exception) {
            null
        } ?: return@withContext ""

        val candidates = mutableListOf<String>()

        try {
            val t = normalize(recognize(processed.montageBitmap))
            if (t.isNotEmpty()) candidates += t
        } catch (_: Exception) {}
        try {
            val t = normalize(recognize(processed.cleanBitmap))
            if (t.isNotEmpty()) candidates += t
        } catch (_: Exception) {}

        candidates.firstOrNull { it.length == 5 }?.let { return@withContext it }

        if (processed.charBitmaps.size == 5) {
            val sb = StringBuilder()
            for (b in processed.charBitmaps) {
                val t = try { normalize(recognize(b)) } catch (_: Exception) { "" }
                if (t.isNotEmpty()) sb.append(t[0])
            }
            if (sb.length == 5) return@withContext sb.toString()
        }

        candidates.filter { it.length in 4..6 }.maxByOrNull { it.length } ?: ""
    }

    private suspend fun recognize(bitmap: Bitmap): String {
        val input = InputImage.fromBitmap(bitmap, 0)
        val res = recognizer.process(input).awaitTask()
        val sb = StringBuilder()
        for (block in res.textBlocks) {
            for (line in block.lines) {
                for (el in line.elements) {
                    sb.append(el.text)
                }
            }
        }
        return if (sb.isNotEmpty()) sb.toString() else res.text
    }

    private fun normalize(raw: String): String =
        raw.uppercase().replace(Regex("[^A-Z0-9]"), "")

    private suspend fun <T> Task<T>.awaitTask(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { if (cont.isActive) cont.resume(it) }
        addOnFailureListener { if (cont.isActive) cont.resumeWithException(it) }
        addOnCanceledListener { if (cont.isActive) cont.cancel() }
    }
}