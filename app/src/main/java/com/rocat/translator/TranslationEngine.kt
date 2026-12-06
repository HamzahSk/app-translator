package com.rocat.translator

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.util.Log
import com.google.android.gms.tasks.Task
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.rocat.translator.online.OnlineTranslator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * PHASE 8 FIX: Smart merged block produced by [TranslationEngine.mergeBlocks].
 *
 * ML Kit tends to fragment a single speech bubble into multiple [Text.TextBlock]
 * entries. When drawn naively, each fragment shows its own overlay and they stack
 * on top of each other. To fix that we pre-merge neighbouring fragments into a
 * single bubble that:
 *  - has a combined bounding box ([rect])
 *  - holds the concatenated original text ([text], joined with `\n`)
 *  - retains source line geometry so grouping can reject incompatible font sizes
 *    and refuse to fuse a tiny dialogue line with a giant SFX burst.
 */
data class MergedBlock(
    val text: String,
    val rect: Rect,
    val lineHeight: Float,
    val rotation: Float = 0f,
    val sampledColor: Int = android.graphics.Color.WHITE,
    val detectedTextColor: Int = android.graphics.Color.BLACK,
)

/**
 * Coordinates OCR, language identification, offline/online translation, and overlay rendering.
 *
 * Native ML Kit tasks own their clients/bitmaps until completion. Coroutine cancellation
 * stops stale rendering immediately, while a task limiter bounds outstanding native OCR.
 */
class TranslationEngine(private val context: Context) {

    private val overlayManager = OverlayManager(context)
    private val config = ConfigManager(context)

    // ISSUE-011 FIX: Everything runs off the main thread. Heavy clients are
    // initialized lazily (only on first use) so the service starts instantly.
    private val engineJob = SupervisorJob()
    private val scope = CoroutineScope(engineJob + Dispatchers.Default)

    @Volatile private var activeJob: Job? = null

    private val processIdRef = java.util.concurrent.atomic.AtomicReference<String?>()
    private var activeProcessId: String?
        get() = processIdRef.get()
        set(value) {
            processIdRef.set(value)
        }

    @Volatile private var networkAvailable = true
    private val pipelineMutex = Mutex()

    // A cancelled coroutine cannot stop a native Task. Keep its permit until completion
    // so repeated scroll/capture events cannot accumulate unbounded native OCR work.
    private val ocrSlots = OcrTaskLimiter(2)

    private val statusBarHeight: Int by lazy {
        val resourceId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        if (resourceId > 0) context.resources.getDimensionPixelSize(resourceId) else 0
    }

    // Lazy: network client is only built when online mode is actually used.
    private val onlineTranslator by lazy { OnlineTranslator(context) }

    private data class PipelineSettings(
        val sourceLanguage: String,
        val targetLanguage: String,
        val mode: String,
        val loadingPrefix: String,
        val originX: Int,
        val originY: Int,
        val captureWidth: Int,
        val captureHeight: Int,
    ) {
        fun loadingKey(suffix: String): String = "$loadingPrefix:$suffix"
    }

    private suspend fun showScanningIndicator(settings: PipelineSettings) {
        val metrics = context.resources.displayMetrics
        val width = (metrics.widthPixels * 0.42f).toInt().coerceIn(1, settings.captureWidth)
        val height = (48 * metrics.density).toInt().coerceIn(1, settings.captureHeight)
        val left = (settings.captureWidth - width) / 2
        val top = ((settings.captureHeight - height) / 3).coerceAtLeast(0)
        adjustedBoundingBox(Rect(left, top, left + width, top + height), settings)?.let { drawLoading(it, settings.loadingKey("scan")) }
    }

    private suspend fun drawLoading(bounds: Rect, key: String) = withContext(Dispatchers.Main) {
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        if (!TranslationControlState.paused) overlayManager.drawLoadingBubble(bounds, key)
    }

    // FASE 6 FIX: ML Kit can freeze internally and hang the coroutine forever.
    // Wrap every on-device .await() call with a bounded timeout so a stuck model
    // throws TimeoutCancellationException instead of blocking all future captures.
    private suspend fun <T> mlKitCall(tag: String, block: suspend () -> T): T? = try {
        withTimeout(ML_KIT_TIMEOUT_MS) { block() }
    } catch (e: TimeoutCancellationException) {
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        Log.e("Translator", "$tag timed out after ${ML_KIT_TIMEOUT_MS}ms")
        null
    }

    // PHASE 7 FIX: Client creation happens OUTSIDE the lock. TextRecognition.
    // getClient() can take time on first call; previously it ran inside a
    // synchronized block, so a pre-load warm-up could block a real capture's
    // getRecognizer() and stall the first screenshot.
    private fun createRecognizer(code: String): TextRecognizer = when (ocrScriptForLanguage(code)) {
        "ja" -> TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
        "ko" -> TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
        "zh" -> TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
        "hi" -> TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build())
        else -> TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    private suspend fun recognize(code: String, bitmap: Bitmap, tag: String): Text? {
        // Bound queueing and native execution separately. Capture a lease outside the
        // timeout return value so prompt timeout cancellation cannot lose a permit.
        var lease: OcrTaskLimiter.Lease? = null
        var handedOff = false
        try {
            withTimeout(20_000L) { lease = ocrSlots.acquire() }
            val acquired = checkNotNull(lease)
            handedOff = true
            return recognizeWithPermit(code, bitmap, tag, acquired)
        } finally {
            if (!handedOff) lease?.close()
        }
    }

    private suspend fun recognizeWithPermit(code: String, bitmap: Bitmap, tag: String, lease: OcrTaskLimiter.Lease): Text? {
        var taskOwnsResources = false
        var owned: Bitmap? = null
        var recognizer: TextRecognizer? = null
        try {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val image = checkNotNull(bitmap.copy(Bitmap.Config.ARGB_8888, false))
            owned = image
            val client = createRecognizer(code)
            recognizer = client
            val task = client.process(InputImage.fromBitmap(image, 0))
            task.addOnCompleteListener(java.util.concurrent.Executor { it.run() }) {
                try {
                    client.close()
                } finally {
                    image.recycle()
                    lease.close()
                }
            }
            taskOwnsResources = true
            return mlKitCall(tag) { task.await() }
        } finally {
            if (!taskOwnsResources) {
                try {
                    recognizer?.close()
                } finally {
                    owned?.recycle()
                    lease.close()
                }
            }
        }
    }

    private suspend fun identifyLanguage(text: String): String? {
        val identifier = LanguageIdentification.getClient()
        val task = try {
            identifier.identifyLanguage(text)
        } catch (e: Exception) {
            identifier.close()
            throw e
        }
        task.addOnCompleteListener(java.util.concurrent.Executor { it.run() }) { identifier.close() }
        return mlKitCall("LanguageIdentify") { task.await() }
    }

    // ISSUE-011 FIX: Async pipeline. Bitmap conversion + OCR + translation all run
    // on Dispatchers.IO, so the main thread is never blocked.
    fun processImage(bitmap: Bitmap, originX: Int = 0, originY: Int = 0) {
        activeJob?.cancel()
        overlayManager.clearOverlays()
        activeProcessId?.let { ProcessMonitor.finish(it, "Superseded by a newer capture", "CANCELLED") }
        val processId = "translation-${System.nanoTime()}"
        val settings = PipelineSettings(config.sourceLanguage, config.targetLanguage, config.translationMode, processId, originX, originY, bitmap.width, bitmap.height)
        activeProcessId = processId
        ProcessMonitor.start(processId, "Pipeline", "Queued for OCR")
        activeJob = scope.launch(Dispatchers.IO) {
            try {
                pipelineMutex.withLock {
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    withTimeout(90_000L) { processImageInternal(bitmap, settings) }
                }
                ProcessMonitor.finish(processId, "OCR and translation pipeline completed")
            } catch (timeout: TimeoutCancellationException) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                ProcessMonitor.finish(processId, "Pipeline deadline exceeded", "FAILED")
                withContext(Dispatchers.Main) {
                    if (activeProcessId == processId && !TranslationControlState.paused) {
                        android.widget.Toast.makeText(context, I18nManager(context).get("pipeline_failed"), android.widget.Toast.LENGTH_LONG).show()
                    }
                }
            } catch (ce: CancellationException) {
                ProcessMonitor.finish(processId, "Pipeline cancelled", "CANCELLED")
                throw ce
            } catch (e: Exception) {
                ProcessMonitor.finish(processId, "Pipeline failed; check packages or provider settings", "FAILED")
                Log.e("Translator", "Processing failed")
                withContext(Dispatchers.Main) {
                    if (activeProcessId == processId && !TranslationControlState.paused) {
                        android.widget.Toast.makeText(context, I18nManager(context).get("pipeline_failed"), android.widget.Toast.LENGTH_LONG).show()
                    }
                }
            } finally {
                processIdRef.compareAndSet(processId, null)
            }
        }.also { job ->
            // Completion runs even if cancellation happens before launch starts.
            job.invokeOnCompletion { if (!bitmap.isRecycled) bitmap.recycle() }
        }
    }

    private suspend fun processImageInternal(bitmap: Bitmap, settings: PipelineSettings) {
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        showScanningIndicator(settings)
        try {
            if (settings.sourceLanguage == "auto") {
                val installedCodes = listOf("ja", "ko", "zh", "hi", "en")
                runFallbackChain(installedCodes, bitmap, settings)
            } else {
                try {
                    val text = recognize(settings.sourceLanguage, bitmap, "OCR")
                    overlayManager.removeLoading(settings.loadingKey("scan"))
                    checkNotNull(text) { "OCR timed out" }
                    if (text.text.isNotBlank()) identifyAndTranslate(text, bitmap, settings)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    throw e
                }
            }
        } finally {
            overlayManager.removeLoading(settings.loadingKey("scan"))
        }
    }

    private suspend fun runFallbackChain(codes: List<String>, bitmap: Bitmap, settings: PipelineSettings) {
        val candidates = coroutineScope {
            codes.map { code ->
                async {
                    try {
                        code to recognize(code, bitmap, "OCR-$code")
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        code to null
                    }
                }
            }.awaitAll()
        }
        val best = candidates.filter { it.second != null }.maxByOrNull { (code, text) -> ocrCandidateScore(code, text!!.text) }?.second
        overlayManager.removeLoading(settings.loadingKey("scan"))
        val selected = best
        if (selected != null) {
            identifyAndTranslate(selected, bitmap, settings)
        } else {
            error("No OCR recognizer completed; check OCR modules")
        }
    }

    private suspend fun identifyAndTranslate(visionText: Text, bitmap: Bitmap, settings: PipelineSettings) {
        val fullText = visionText.text
        try {
            activeProcessId?.let { ProcessMonitor.update(it, "OCR", "Identifying source language", "RUNNING") }
            val identified = if (settings.sourceLanguage == "auto") {
                identifyLanguage(fullText)
            } else {
                settings.sourceLanguage
            }
            val languageCode = resolveTranslationLanguage(identified)
                ?: throw IllegalArgumentException("Source language could not be identified")

            // Lanjut gas translate
            if (settings.mode != "offline" && networkAvailable) {
                activeProcessId?.let { ProcessMonitor.update(it, "Translator", "Online batch request via ${config.apiProvider}", "RUNNING") }
                onlineTranslate(visionText, languageCode, bitmap, settings)
            } else {
                activeProcessId?.let { ProcessMonitor.update(it, "Translator", "Offline ML Kit: $languageCode to ${settings.targetLanguage}", "RUNNING") }
                translateBlocks(visionText, languageCode, bitmap, settings)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw e
        }
    }

    private suspend fun translateBlocks(visionText: Text, sourceLangCode: String, bitmap: Bitmap, settings: PipelineSettings) {
        val source = com.google.mlkit.nl.translate.TranslateLanguage.fromLanguageTag(sourceLangCode)
            ?: throw IllegalArgumentException("Unsupported source language")
        val targetLangCode = com.google.mlkit.nl.translate.TranslateLanguage.fromLanguageTag(settings.targetLanguage)
            ?: throw IllegalArgumentException("Unsupported target language")

        val mergedBlocks = mergeBlocks(visionText.textBlocks, bitmap)
        if (mergedBlocks.isEmpty()) return
        val translator = Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(source).setTargetLanguage(targetLangCode).build())
        var releaseTranslator: (() -> Unit) = { translator.close() }
        try {
            mergedBlocks.forEachIndexed { index, block ->
                adjustedBoundingBox(block.rect, settings)?.let { drawLoading(it, settings.loadingKey("offline_$index")) }
            }
            withTimeout(30_000L) {
                translator.downloadModelIfNeeded().also { task ->
                    releaseTranslator = {
                        task.addOnCompleteListener(java.util.concurrent.Executor { it.run() }) { translator.close() }
                        Unit
                    }
                }.await()
            }
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val translatedBubbles = mutableListOf<OverlayManager.Bubble>()
            for ((index, block) in mergedBlocks.withIndex()) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                val rect = adjustedBoundingBox(block.rect, settings) ?: continue
                try {
                    val translatedText =
                        mlKitCall("Translate") {
                            translator.translate(block.text).also { task ->
                                releaseTranslator = {
                                    task.addOnCompleteListener(java.util.concurrent.Executor { it.run() }) { translator.close() }
                                    Unit
                                }
                            }.await()
                        }
                    checkNotNull(translatedText) { "Translation timed out" }
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    if (translatedText.isNotBlank()) {
                        translatedBubbles += OverlayManager.Bubble(translatedText, rect, block.rotation, block.sampledColor, block.detectedTextColor)
                    }
                    overlayManager.removeLoading(settings.loadingKey("offline_$index"))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    throw e
                }
            }
            if (activeJob == null || TranslationControlState.paused) {
                return
            }

            withContext(Dispatchers.Main) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                if (!TranslationControlState.paused && translatedBubbles.isNotEmpty()) overlayManager.drawTranslationBatch(translatedBubbles)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw e
        } finally {
            mergedBlocks.indices.forEach { overlayManager.removeLoading(settings.loadingKey("offline_$it")) }
            releaseTranslator()
        }
    }

    // ISSUE-012 FIX: Online translation mode (OpenAI / Gemini compatible APIs).
    private suspend fun onlineTranslate(visionText: Text, sourceLangCode: String, bitmap: Bitmap, settings: PipelineSettings) {
        // PHASE 8 FIX: Merge neighbouring fragments into single bubbles before
        // sending them to the API so we get one translated result per bubble
        // and one overlay per bubble instead of overlapping duplicates.
        val blocks = mergeBlocks(visionText.textBlocks, bitmap)
            .filter { it.text.isNotBlank() && adjustedBoundingBox(it.rect, settings) != null }
        if (blocks.isEmpty()) return
        blocks.forEachIndexed { index, block ->
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            drawLoading(adjustedBoundingBox(block.rect, settings)!!, settings.loadingKey(index.toString()))
        }
        try {
            val translated = onlineTranslator.translateBatch(blocks.map { it.text }, settings.targetLanguage)
            if (translated == null) {
                if (!networkAvailable) translateBlocks(visionText, sourceLangCode, bitmap, settings) else error("Invalid online response")
                return
            }
            val translatedBubbles = mutableListOf<OverlayManager.Bubble>()
            blocks.forEachIndexed { index, block ->
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                val text = translated.getOrNull(index) ?: return@forEachIndexed
                adjustedBoundingBox(block.rect, settings)?.let { box ->
                    translatedBubbles += OverlayManager.Bubble(text, box, block.rotation, block.sampledColor, block.detectedTextColor)
                }
            }
            if (activeJob == null || TranslationControlState.paused) {
                return
            }

            withContext(Dispatchers.Main) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                if (!TranslationControlState.paused && translatedBubbles.isNotEmpty()) overlayManager.drawTranslationBatch(translatedBubbles)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: NullPointerException) {
            Log.e("Translator", "Online batch contained null data", e)
        } catch (e: IndexOutOfBoundsException) {
            Log.e("Translator", "Online batch segment count mismatch", e)
        } catch (e: Exception) {
            Log.e("Translator", "Online batch translation failed")
            if (!networkAvailable) translateBlocks(visionText, sourceLangCode, bitmap, settings) else throw e
        } finally {
            blocks.indices.forEach { overlayManager.removeLoading(settings.loadingKey(it.toString())) }
        }
    }

    // ISSUE-010 FIX: Clean up all resources
    fun close() {
        cancelAllProcesses()
        scope.cancel()

        overlayManager.clearOverlays()
    }

    fun clearOverlays() {
        cancelActivePipeline()
        overlayManager.clearOverlays()
    }

    fun cancelAllProcesses() {
        cancelActivePipeline()
        overlayManager.clearOverlays()
    }

    private fun cancelActivePipeline() {
        activeJob?.cancel()
        activeJob = null
        activeProcessId?.let { ProcessMonitor.finish(it, "Cancelled by process control", "CANCELLED") }
        activeProcessId = null
    }

    fun onConnectivityChanged(available: Boolean) {
        networkAvailable = available
    }

    fun hardPause() {
        cancelAllProcesses()
        overlayManager.clearOverlays()
    }

    private suspend fun mergeBlocks(blocks: List<Text.TextBlock>, bitmap: Bitmap): List<MergedBlock> {
        val fragments = blocks.flatMap { it.lines }.mapNotNull { line ->
            val rect = line.boundingBox ?: return@mapNotNull null
            if (line.text.isBlank() || rect.isEmpty) return@mapNotNull null
            val rotation = if (config.isAutoRotateEnabled) {
                line.cornerPoints?.takeIf { it.size >= 2 }?.let { p ->
                    Math.toDegrees(kotlin.math.atan2((p[1].y - p[0].y).toDouble(), (p[1].x - p[0].x).toDouble())).toFloat()
                } ?: 0f
            } else {
                0f
            }
            MergedBlock(line.text.trim(), Rect(rect), rect.height().toFloat(), rotation)
        }
        val groups = groupDialogueLines(
            fragments.map { DialogueLine(it.rect.left, it.rect.top, it.rect.right, it.rect.bottom, it.rotation) },
            config.mergeVerticalGapMultiplier,
            config.mergeHorizontalGapRatio,
            config.mergeSizeTolerance,
        ) { a, b -> hasPanelBoundary(bitmap, fragments[a].rect, fragments[b].rect) }
        return groups.map { indices ->
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val first = fragments[indices.first()]
            val rect = Rect(first.rect)
            indices.forEach { rect.union(fragments[it].rect) }
            val bg = getDominantBackgroundColor(bitmap, rect)
            first.copy(
                text = indices.joinToString("\n") { fragments[it].text },
                rect = rect,
                sampledColor = bg,
                detectedTextColor = if (config.autoDetectTextColor) getBodyTextColor(bitmap, rect, bg) else android.graphics.Color.BLACK,
            )
        }
    }

    /** A continuous contrasting stripe in the gap is evidence of a panel/bubble border. */
    private fun hasPanelBoundary(bitmap: Bitmap, a: Rect, b: Rect): Boolean {
        val left = maxOf(a.left, b.left).coerceIn(0, bitmap.width - 1)
        val right = minOf(a.right, b.right).coerceIn(left, bitmap.width - 1)
        val top = a.bottom.coerceIn(0, bitmap.height - 1)
        val bottom = b.top.coerceIn(0, bitmap.height - 1)
        if (bottom <= top || right <= left) return false
        val backgroundA = getDominantBackgroundColor(bitmap, a)
        val backgroundB = getDominantBackgroundColor(bitmap, b)
        fun contrasts(color: Int, bg: Int): Boolean {
            val dr = android.graphics.Color.red(color) - android.graphics.Color.red(bg)
            val dg = android.graphics.Color.green(color) - android.graphics.Color.green(bg)
            val db = android.graphics.Color.blue(color) - android.graphics.Color.blue(bg)
            return dr * dr + dg * dg + db * db > 3 * 70 * 70
        }
        for (y in top until bottom step maxOf(1, (bottom - top) / 16)) {
            var contrasting = 0
            repeat(12) { sample ->
                val color = bitmap.getPixel(left + (right - left) * sample / 11, y)
                if (contrasts(color, backgroundA) && contrasts(color, backgroundB)) contrasting++
            }
            if (contrasting >= 10) return true
        }
        return false
    }

    private fun getDominantBackgroundColor(bitmap: Bitmap, rect: Rect): Int {
        val left = rect.left.coerceIn(0, bitmap.width - 1)
        val right = (rect.right - 1).coerceIn(0, bitmap.width - 1)
        val top = rect.top.coerceIn(0, bitmap.height - 1)
        val bottom = (rect.bottom - 1).coerceIn(0, bitmap.height - 1)
        if (right < left || bottom < top) return android.graphics.Color.WHITE
        val counts = HashMap<Int, Int>()
        fun sample(x: Int, y: Int) {
            val color = bitmap.getPixel(x, y)
            counts[color] = (counts[color] ?: 0) + 1
        }
        for (x in left..right step maxOf(1, (right - left) / 64)) {
            sample(x, top)
            sample(x, bottom)
        }
        for (y in (top + 1) until bottom step maxOf(1, (bottom - top) / 64)) {
            sample(left, y)
            sample(right, y)
        }
        return counts.maxByOrNull { it.value }?.key ?: bitmap.getPixel(left, top)
    }

    /**
     * Finds the glyph fill instead of its outline. Colors are quantized to absorb
     * antialiasing, background-like pixels are rejected, and candidates touching
     * the background frequently are penalized because those pixels are normally
     * the outer stroke or shadow. The fill sits inside that stroke and therefore
     * has substantially fewer background neighbours.
     */
    private fun getBodyTextColor(bitmap: Bitmap, rect: Rect, backgroundColor: Int): Int {
        val left = rect.left.coerceIn(0, bitmap.width - 1)
        val right = (rect.right - 1).coerceIn(left, bitmap.width - 1)
        val top = rect.top.coerceIn(0, bitmap.height - 1)
        val bottom = (rect.bottom - 1).coerceIn(top, bitmap.height - 1)
        val insetX = ((right - left + 1) * 0.08f).toInt()
        val insetY = ((bottom - top + 1) * 0.08f).toInt()
        val counts = HashMap<Int, Int>()
        val backgroundTouches = HashMap<Int, Int>()

        fun quantize(color: Int): Int = android.graphics.Color.rgb(
            android.graphics.Color.red(color) and 0xE0,
            android.graphics.Color.green(color) and 0xE0,
            android.graphics.Color.blue(color) and 0xE0,
        )
        fun distance(a: Int, b: Int): Double {
            val dr = android.graphics.Color.red(a) - android.graphics.Color.red(b)
            val dg = android.graphics.Color.green(a) - android.graphics.Color.green(b)
            val db = android.graphics.Color.blue(a) - android.graphics.Color.blue(b)
            return kotlin.math.sqrt((dr * dr + dg * dg + db * db).toDouble())
        }
        val bg = quantize(backgroundColor)
        for (y in (top + insetY)..(bottom - insetY).coerceAtLeast(top + insetY) step maxOf(1, (bottom - top) / 40)) {
            for (x in (left + insetX)..(right - insetX).coerceAtLeast(left + insetX) step maxOf(1, (right - left) / 40)) {
                val color = quantize(bitmap.getPixel(x, y))
                if (distance(color, bg) < 56.0) continue
                counts[color] = (counts[color] ?: 0) + 1
                val touchesBackground = listOf(x - 1 to y, x + 1 to y, x to y - 1, x to y + 1).any { (nx, ny) ->
                    nx !in 0 until bitmap.width || ny !in 0 until bitmap.height || distance(quantize(bitmap.getPixel(nx, ny)), bg) < 48.0
                }
                if (touchesBackground) backgroundTouches[color] = (backgroundTouches[color] ?: 0) + 1
            }
        }
        val winner = counts.maxByOrNull { (color, count) ->
            val exposedRatio = (backgroundTouches[color] ?: 0).toDouble() / count.coerceAtLeast(1)
            count * distance(color, bg) * (1.0 - exposedRatio.coerceIn(0.0, 0.9))
        }?.key ?: return android.graphics.Color.BLACK
        return winner or 0xFF000000.toInt()
    }

    private fun adjustedBoundingBox(original: Rect?, settings: PipelineSettings): Rect? {
        if (original == null) return null
        return CaptureRegion(original.left, original.top, original.right, original.bottom)
            .inOverlay(settings.originX, settings.originY, statusBarHeight)
            ?.let { Rect(it.left, it.top, it.right, it.bottom) }
    }

    private companion object {
        const val ML_KIT_TIMEOUT_MS = 7_000L

        // PHASE 8 FIX: Smart merge tuning. Tuned empirically for manga/comic
        // dialogue vs SFX, but conservative enough to keep clearly distinct
        // bubbles separate.
    }
}

// ISSUE-011 FIX: Bridge ML Kit's callback-based APIs into suspend functions.
internal suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { cont ->
    addOnCompleteListener(java.util.concurrent.Executor { it.run() }) { task ->
        if (cont.isActive) {
            when {
                task.isCanceled -> cont.cancel()
                task.isSuccessful -> cont.resume(task.result)
                else -> cont.resumeWithException(task.exception ?: IllegalStateException("ML Kit task failed"))
            }
        }
    }
}
