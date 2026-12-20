package tr.edu.deu.sakainotifier.data.api

import java.io.File
import tr.edu.deu.sakainotifier.data.captcha.CaptchaOcrReader

data class ObsCaptchaChallenge(
    val preLoginCookie: String,
    val imageBytes: ByteArray,
    val contentType: String = "image/png"
) {
    fun saveToFile(targetFile: File): File {
        targetFile.parentFile?.mkdirs()
        targetFile.writeBytes(imageBytes)
        return targetFile
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false
        other as ObsCaptchaChallenge
        if (preLoginCookie != other.preLoginCookie) return false
        if (!imageBytes.contentEquals(other.imageBytes)) return false
        if (contentType != other.contentType) return false
        return true
    }

    override fun hashCode(): Int {
        var result = preLoginCookie.hashCode()
        result = 31 * result + imageBytes.contentHashCode()
        result = 31 * result + contentType.hashCode()
        return result
    }
}

fun interface ObsCaptchaInputHandler {
    suspend fun requestCaptchaCode(challenge: ObsCaptchaChallenge): String?
}

class DefaultObsCaptchaInputHandler(
    private val ocrReader: CaptchaOcrReader = CaptchaOcrReader()
) : ObsCaptchaInputHandler {

    override suspend fun requestCaptchaCode(challenge: ObsCaptchaChallenge): String? {
        val code = try {
            ocrReader.readCaptcha(challenge.imageBytes)
        } catch (_: Exception) {
            ""
        }.trim().uppercase()

        android.util.Log.d("ObsCaptcha", "OCR sonucu='$code' (len=${code.length})")
        return code.takeIf { it.length == 5 }
    }
}