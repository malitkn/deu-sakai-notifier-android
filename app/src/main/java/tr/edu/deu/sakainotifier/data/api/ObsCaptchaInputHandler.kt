package tr.edu.deu.sakainotifier.data.api

import java.io.File
import tr.edu.deu.sakainotifier.data.captcha.CaptchaOcrReader

/**
 * OBS (`obs.deu.edu.tr/login.php`) girişi için sunucudan indirilen güvenlik kodu
 * (CAPTCHA) görselini ve aynı oturuma ait `PHPSESSID` çerezini taşır.
 *
 * - `imageBytes`: `captcha.php` görselinin ham baytları (PNG/JPEG).
 *   Android'de doğrudan `BitmapFactory.decodeByteArray(challenge.imageBytes, 0, challenge.imageBytes.size)`
 *   ile ekrana basılabilir veya [saveToFile] ile dosyaya yazılabilir.
 * - `preLoginCookie`: Görselle eşleşen `PHPSESSID=...` çerezi. `POST /login.php` sırasında
 *   bu çerezin gönderilmesi zorunludur; aksi halde girilen kod geçersiz sayılır.
 */
data class ObsCaptchaChallenge(
    val preLoginCookie: String,
    val imageBytes: ByteArray,
    val contentType: String = "image/png"
) {
    /**
     * İsteğe bağlı olarak görsel baytlarını belirtilen dosyaya yazar ve dosyayı döner.
     * Örnek: `challenge.saveToFile(File(context.cacheDir, "obs_captcha.png"))`
     */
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

/**
 * Uygulama kullanıcıdan OBS güvenlik kodunu almak istediğinde çağrılan arayüz.
 */
fun interface ObsCaptchaInputHandler {
    /**
     * @param challenge İndirilen CAPTCHA görseli ve ön oturum çerezi.
     * @return Kullanıcının girdiği 5 haneli güvenlik kodu (örn. `"A1B2C"`),
     *         veya kullanıcı iptal ederse `null`.
     */
    suspend fun requestCaptchaCode(challenge: ObsCaptchaChallenge): String?
}

/**
 * Kendi arayüzünüzü (örneğin bir Compose AlertDialog veya BottomSheet) bağlamanız için
 * hazır bırakılmış varsayılan kanca sınıfı.
 *
 * Kullanım:
 * 1. `challenge.imageBytes` (veya `challenge.saveToFile(...)`) ile görseli kullanıcıya gösterin.
 * 2. Kullanıcının yazdığı 5 haneli kodu bu fonksiyondan `return` edin.
 *    (Dönülen kod otomatik olarak `DebisClient.loginWithCaptcha` içindeki `kapca` alanına eklenir.)
 */
class DefaultObsCaptchaInputHandler(
    private val ocrReader: CaptchaOcrReader = CaptchaOcrReader()
) : ObsCaptchaInputHandler {

    override suspend fun requestCaptchaCode(challenge: ObsCaptchaChallenge): String? {
        // Artık UI diyaloğu yok; doğrudan indirilen görseli OCR ile okuyoruz.
        val code = ocrReader.readCaptcha(challenge.imageBytes)

        // DEBİS/OBS kodları 5 karakterdir. 5 değilse veya boşsa başarısız say.
        return if (code.length == 5) code else null
    }
}
