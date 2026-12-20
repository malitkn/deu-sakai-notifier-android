package tr.edu.deu.sakainotifier.data.captcha

import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

class CaptchaOcrReader {

    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    /**
     * Ham CAPTCHA byte'larını alır, temizler ve 5 haneli kodu (A-Z, 0-9) döner.
     * Okuyamazsa boş string döner.
     */
    suspend fun readCaptcha(imageBytes: ByteArray): String = withContext(Dispatchers.Default) {
        val cleanBitmap = CaptchaImagePreprocessor.preprocessToOcrBitmap(imageBytes) ?: return@withContext ""
        try {
            val inputImage = InputImage.fromBitmap(cleanBitmap, 0)
            val result = recognizer.process(inputImage).await()
            result.text
                .uppercase()
                .replace(Regex("[^A-Z0-9]"), "")
        } catch (e: Exception) {
            ""
        }
    }
}