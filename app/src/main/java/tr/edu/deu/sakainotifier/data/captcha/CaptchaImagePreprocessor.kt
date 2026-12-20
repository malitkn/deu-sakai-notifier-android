package tr.edu.deu.sakainotifier.data.captcha

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import kotlin.math.abs
import kotlin.math.max

object CaptchaImagePreprocessor {

    data class ProcessedCaptcha(
        val cleanBitmap: Bitmap,
        val montageBitmap: Bitmap,
        val charBitmaps: List<Bitmap>
    )

    private data class Component(
        val id: Int,
        val area: Int,
        val minX: Int,
        val maxX: Int,
        val minY: Int,
        val maxY: Int
    ) {
        val width get() = maxX - minX + 1
        val height get() = maxY - minY + 1
    }

    private data class Candidate(
        val mask: BooleanArray,
        val groups: List<List<Component>>,
        val score: Int
    )

    fun preprocess(imageBytes: ByteArray): ProcessedCaptcha? {
        val original = BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size) ?: return null
        val w = original.width
        val h = original.height
        if (w <= 0 || h <= 0) return null

        val pixels = IntArray(w * h)
        original.getPixels(pixels, 0, w, 0, 0, w, h)

        val gray = IntArray(w * h)
        var sum = 0L
        for (i in pixels.indices) {
            val p = pixels[i]
            val l = (Color.red(p) * 0.299 + Color.green(p) * 0.587 + Color.blue(p) * 0.114).toInt()
            gray[i] = l
            sum += l
        }
        val darkBg = (sum / gray.size) < 128
        val thresholds = if (darkBg) listOf(110, 130, 150) else listOf(120, 140, 160, 180)

        var best: Candidate? = null

        for (th in thresholds) {
            val ink = BooleanArray(w * h) { if (darkBg) gray[it] > th else gray[it] < th }
            val cleanedMask = if (darkBg) removeThinAndNoiseDark(ink, w, h) else removeThinAndNoiseLight(ink, w, h)
            val (labels, comps) = findComponents(cleanedMask, w, h)
            if (comps.isEmpty()) continue

            val usable = comps.filter { c ->
                c.area >= 5 &&
                    c.height >= 2 &&
                    c.width >= 2 &&
                    !(c.width > w * 0.5 && c.height < h * 0.35) &&
                    !(c.height > h * 0.95 && c.width < w * 0.1)
            }
            if (usable.isEmpty()) continue

            val sorted = usable.sortedBy { it.minX }
            val groups = mutableListOf<MutableList<Component>>()
            for (c in sorted) {
                val last = groups.lastOrNull()
                if (last != null) {
                    val gMaxX = last.maxOf { it.maxX }
                    val gMinY = last.minOf { it.minY }
                    val gMaxY = last.maxOf { it.maxY }
                    val xOverlap = c.minX <= gMaxX + 2
                    val yOverlap = c.minY <= gMaxY + 2 && c.maxY >= gMinY - 2
                    if (xOverlap && yOverlap) {
                        last.add(c)
                        continue
                    }
                }
                groups.add(mutableListOf(c))
            }

            val minH = max(6, (h * 0.26).toInt())
            val maxW = (w * 0.42).toInt()
            val charGroups = groups.filter { g ->
                val minX = g.minOf { it.minX }; val maxX = g.maxOf { it.maxX }
                val minY = g.minOf { it.minY }; val maxY = g.maxOf { it.maxY }
                val gw = maxX - minX + 1
                val gh = maxY - minY + 1
                val gArea = g.sumOf { it.area }
                gh >= minH && gh <= (h * 0.95).toInt() &&
                    gw >= 2 && gw <= maxW &&
                    gArea >= max(10, minH) &&
                    gw <= gh * 2.4 + 4
            }.map { it.toList() }

            if (charGroups.isEmpty()) continue
            val score = scoreGroups(charGroups, w, h)
            val candidate = Candidate(cleanedMask, charGroups, score)
            if (best == null || candidate.score > best!!.score) {
                best = candidate
            }
            if (charGroups.size == 5 && score >= 100) break
        }

        val chosen = best ?: return null
        if (chosen.groups.isEmpty()) return null
        return buildOutput(chosen, w, h)
    }

    private fun removeThinAndNoiseLight(ink: BooleanArray, w: Int, h: Int): BooleanArray {
        val eroded = BooleanArray(w * h)
        for (y in 0 until h - 1) {
            for (x in 0 until w - 1) {
                val i = y * w + x
                if (ink[i] && ink[i + 1] && ink[i + w] && ink[i + w + 1]) {
                    eroded[i] = true
                }
            }
        }
        var rec = eroded.copyOf()
        repeat(2) {
            rec = dilate3x3And(rec, ink, w, h)
        }
        return rec
    }

    private fun removeThinAndNoiseDark(ink: BooleanArray, w: Int, h: Int): BooleanArray {
        val out = BooleanArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                var count = 0
                for (dy in -1..1) for (dx in -1..1) {
                    val nx = (x + dx).coerceIn(0, w - 1)
                    val ny = (y + dy).coerceIn(0, h - 1)
                    if (ink[ny * w + nx]) count++
                }
                out[y * w + x] = count >= 5
            }
        }
        return out
    }

    private fun dilate3x3And(src: BooleanArray, constraint: BooleanArray, w: Int, h: Int): BooleanArray {
        val dst = BooleanArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val i = y * w + x
                if (!constraint[i]) continue
                var any = false
                outer@ for (dy in -1..1) for (dx in -1..1) {
                    val nx = x + dx; val ny = y + dy
                    if (nx in 0 until w && ny in 0 until h && src[ny * w + nx]) {
                        any = true; break@outer
                    }
                }
                dst[i] = any
            }
        }
        return dst
    }

    private fun scoreGroups(groups: List<List<Component>>, w: Int, h: Int): Int {
        var score = when (groups.size) {
            5 -> 100
            4, 6 -> 60
            in 3..7 -> 30
            else -> 5
        }
        val heights = groups.map { g -> g.maxOf { it.maxY } - g.minOf { it.minY } + 1 }.sorted()
        val med = heights[heights.size / 2]
        for (gh in heights) score -= abs(gh - med)
        for (g in groups) {
            val gw = g.maxOf { it.maxX } - g.minOf { it.minX } + 1
            val gh = g.maxOf { it.maxY } - g.minOf { it.minY } + 1
            if (gw > gh * 1.8) score -= 15
        }
        return score
    }

    private fun buildOutput(chosen: Candidate, w: Int, h: Int): ProcessedCaptcha {
        val (labels, _) = findComponents(chosen.mask, w, h)
        val sortedGroups = chosen.groups.sortedBy { g -> g.minOf { it.minX } }

        val selectedMask = BooleanArray(w * h)
        for (g in sortedGroups) {
            for (c in g) {
                for (y in c.minY..c.maxY) for (x in c.minX..c.maxX) {
                    val idx = y * w + x
                    if (chosen.mask[idx] && labels[idx] == c.id) {
                        selectedMask[idx] = true
                    }
                }
            }
        }
        val cleanPx = IntArray(w * h) { i -> if (selectedMask[i]) Color.BLACK else Color.WHITE }
        val cleanBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        cleanBmp.setPixels(cleanPx, 0, w, 0, 0, w, h)
        val cleanScaled = Bitmap.createScaledBitmap(cleanBmp, w * 3, h * 3, true)

        val charBitmaps = mutableListOf<Bitmap>()
        for (g in sortedGroups) {
            val minX = g.minOf { it.minX }; val maxX = g.maxOf { it.maxX }
            val minY = g.minOf { it.minY }; val maxY = g.maxOf { it.maxY }
            val pad = 3
            val bw = (maxX - minX + 1) + pad * 2
            val bh = (maxY - minY + 1) + pad * 2
            val px = IntArray(bw * bh) { Color.WHITE }
            val ids = g.map { it.id }.toSet()
            for (y in minY..maxY) for (x in minX..maxX) {
                val idx = y * w + x
                if (selectedMask[idx] && labels[idx] in ids) {
                    px[(y - minY + pad) * bw + (x - minX + pad)] = Color.BLACK
                }
            }
            val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
            bmp.setPixels(px, 0, bw, 0, 0, bw, bh)
            val scale = 80f / bh
            val sw = max(1, (bw * scale).toInt())
            charBitmaps.add(Bitmap.createScaledBitmap(bmp, sw, 80, true))
        }

        val spacing = 16
        var totalW = spacing
        for (b in charBitmaps) totalW += b.width + spacing
        val montageH = 96
        val montage = Bitmap.createBitmap(max(1, totalW), montageH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(montage)
        canvas.drawColor(Color.WHITE)
        var curX = spacing
        for (b in charBitmaps) {
            canvas.drawBitmap(b, curX.toFloat(), ((montageH - b.height) / 2).toFloat(), Paint())
            curX += b.width + spacing
        }

        return ProcessedCaptcha(
            cleanBitmap = cleanScaled,
            montageBitmap = montage,
            charBitmaps = charBitmaps
        )
    }

    private fun findComponents(mask: BooleanArray, w: Int, h: Int): Pair<IntArray, List<Component>> {
        val labels = IntArray(w * h)
        val comps = mutableListOf<Component>()
        val queue = IntArray(w * h)
        var nextId = 1

        for (i in mask.indices) {
            if (!mask[i] || labels[i] != 0) continue
            var head = 0; var tail = 0
            queue[tail++] = i
            labels[i] = nextId
            var minX = w; var maxX = -1; var minY = h; var maxY = -1; var area = 0

            while (head < tail) {
                val idx = queue[head++]
                val x = idx % w; val y = idx / w
                area++
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y

                for (dy in -1..1) for (dx in -1..1) {
                    if (dx == 0 && dy == 0) continue
                    val nx = x + dx; val ny = y + dy
                    if (nx in 0 until w && ny in 0 until h) {
                        val nidx = ny * w + nx
                        if (mask[nidx] && labels[nidx] == 0) {
                            labels[nidx] = nextId
                            queue[tail++] = nidx
                        }
                    }
                }
            }
            comps.add(Component(nextId, area, minX, maxX, minY, maxY))
            nextId++
        }
        return labels to comps
    }
}