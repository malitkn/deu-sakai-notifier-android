package tr.edu.deu.sakainotifier.data.captcha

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

    // Lazy: Unit testlerde (JVM) sınıf oluşturulurken ML Kit başlatılmasın
    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    suspend fun readCaptcha(imageBytes: ByteArray): String = withContext(Dispatchers.Default) {
        val cleanBitmap = CaptchaImagePreprocessor.preprocessToOcrBitmap(imageBytes)
            ?: return@withContext ""

        try {
            val inputImage = InputImage.fromBitmap(cleanBitmap, 0)
            val result = recognizer.process(inputImage).awaitTask()

            result.text
                .uppercase()
                .replace(Regex("[^A-Z0-9]"), "")
        } catch (e: Exception) {
            ""
        }
    }

    private suspend fun <T> Task<T>.awaitTask(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { value ->
            if (cont.isActive) cont.resume(value)
        }
        addOnFailureListener { exception ->
            if (cont.isActive) cont.resumeWithException(exception)
        }
        addOnCanceledListener {
            if (cont.isActive) cont.cancel()
        }
    }
}