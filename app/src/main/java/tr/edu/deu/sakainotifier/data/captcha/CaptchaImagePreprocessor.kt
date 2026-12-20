package tr.edu.deu.sakainotifier.data.captcha

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color

object CaptchaImagePreprocessor {

    /**
     * Hem koyu zeminli (VY5IK tarzı) hem açık zeminli dalgalı çizgili (D3NSA tarzı)
     * CAPTCHA görsellerini OCR için temizler.
     */
    fun preprocessToOcrBitmap(imageBytes: ByteArray, scaleFactor: Int = 2): Bitmap? {
        val original = BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size) ?: return null

        val srcW = original.width
        val srcH = original.height
        val srcPixels = IntArray(srcW * srcH)
        original.getPixels(srcPixels, 0, srcW, 0, 0, srcW, srcH)

        // 1. Gri tona çevir ve ortalama parlaklığı bul
        val gray = IntArray(srcPixels.size)
        var lumaSum = 0L
        for (i in srcPixels.indices) {
            val p = srcPixels[i]
            val g = (Color.red(p) * 0.299 + Color.green(p) * 0.587 + Color.blue(p) * 0.114).toInt()
            gray[i] = g
            lumaSum += g
        }
        val avgLuma = lumaSum / srcPixels.size
        val isDarkBackground = avgLuma < 128

        // 2. Native çözünürlükte 3x3 Median Filtre:
        // İnce dalgalı çizgileri ve renkli nokta gürültülerini kırar, kalın harf gövdesini korur.
        val medianNative = applyMedianFilter(gray, srcW, srcH)

        // 3. Eşikleme -> daima BEYAZ zemin (255), SİYAH mürekkep (0)
        val binaryNative = IntArray(srcPixels.size)
        val threshold = if (isDarkBackground) 140 else 155
        for (i in medianNative.indices) {
            val v = medianNative[i]
            val isInk = if (isDarkBackground) v > threshold else v < threshold
            binaryNative[i] = if (isInk) Color.BLACK else Color.WHITE
        }

        // 4. Küçük resmi OCR için büyüt (2x)
        val dstW = srcW * scaleFactor
        val dstH = srcH * scaleFactor
        val scaledBinary = IntArray(dstW * dstH)
        for (y in 0 until dstH) {
            val sy = y / scaleFactor
            for (x in 0 until dstW) {
                val sx = x / scaleFactor
                scaledBinary[y * dstW + x] = binaryNative[sy * srcW + sx]
            }
        }

        // 5. Kalan izole tek pikselleri sil
        val cleaned = removeIsolatedNoise(scaledBinary, dstW, dstH)

        val resultBitmap = Bitmap.createBitmap(dstW, dstH, Bitmap.Config.ARGB_8888)
        resultBitmap.setPixels(cleaned, 0, dstW, 0, 0, dstW, dstH)
        return resultBitmap
    }

    private fun applyMedianFilter(src: IntArray, width: Int, height: Int): IntArray {
        val dst = IntArray(src.size)
        val window = IntArray(9)
        for (y in 0 until height) {
            for (x in 0 until width) {
                var count = 0
                for (dy in -1..1) {
                    val ny = (y + dy).coerceIn(0, height - 1)
                    for (dx in -1..1) {
                        val nx = (x + dx).coerceIn(0, width - 1)
                        window[count++] = src[ny * width + nx]
                    }
                }
                window.sort()
                dst[y * width + x] = window[4]
            }
        }
        return dst
    }

    private fun removeIsolatedNoise(binary: IntArray, width: Int, height: Int): IntArray {
        val dst = binary.copyOf()
        for (y in 1 until height - 1) {
            for (x in 1 until width - 1) {
                val idx = y * width + x
                if (binary[idx] == Color.BLACK) {
                    var blackNeighbors = 0
                    for (dy in -1..1) {
                        for (dx in -1..1) {
                            if (dx == 0 && dy == 0) continue
                            if (binary[(y + dy) * width + (x + dx)] == Color.BLACK) {
                                blackNeighbors++
                            }
                        }
                    }
                    if (blackNeighbors < 2) {
                        dst[idx] = Color.WHITE
                    }
                }
            }
        }
        return dst
    }
}