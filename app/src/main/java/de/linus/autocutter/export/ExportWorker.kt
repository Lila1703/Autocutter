package de.linus.autocutter.export

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import android.util.Log
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequest
import androidx.work.OutOfQuotaPolicy
import androidx.work.Worker
import androidx.work.WorkerParameters
import de.linus.autocutter.ProgressNotification
import de.linus.autocutter.analysis.Segment
import de.linus.autocutter.analysis.UnsupportedVideoException
import java.io.FileOutputStream
import java.io.IOException

enum class ExportMode { SINGLE_VIDEO, SEPARATE_CLIPS }

class ExportWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    private val notification = ProgressNotification(context, id, "Video wird exportiert", 2)
    private val resolver = context.contentResolver

    override fun getForegroundInfo(): ForegroundInfo = notification.foregroundInfo()

    override fun doWork(): Result {
        val source = Uri.parse(inputData.getString(KEY_URI))
        val baseName = inputData.getString(KEY_NAME)!!
        val mode = ExportMode.valueOf(inputData.getString(KEY_MODE)!!)
        val starts = inputData.getLongArray(KEY_STARTS)!!
        val ends = inputData.getLongArray(KEY_ENDS)!!
        val outputs = mutableListOf<Uri>()
        var done = false
        try {
            setForegroundAsync(getForegroundInfo()).get()
            KeyframeCutter(applicationContext, source).use { cutter ->
                val ranges = cutter.snap(starts.indices.map { CutRange(starts[it], ends[it]) }, merge = mode == ExportMode.SINGLE_VIDEO)
                val totalUs = ranges.sumOf { it.durationUs }
                checkSpace(source, totalUs)

                val files = if (mode == ExportMode.SINGLE_VIDEO) listOf(ranges) else ranges.map { listOf(it) }
                var finishedUs = 0L
                files.forEachIndexed { i, fileRanges ->
                    val name = if (mode == ExportMode.SINGLE_VIDEO) "${baseName}_geschnitten.mp4" else "%s_%02d.mp4".format(baseName, i + 1)
                    val uri = createOutput(name).also { outputs += it }
                    val complete = resolver.openFileDescriptor(uri, "rw")!!.use { fd ->
                        cutter.write(fileRanges, FileOutputStream(fd.fileDescriptor), ::isStopped) { us -> report((finishedUs + us).toFloat() / totalUs) }
                    }
                    if (!complete) return Result.failure()
                    finishedUs += fileRanges.sumOf { it.durationUs }
                }
            }
            val visible = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
            outputs.forEach { resolver.update(it, visible, null, null) }
            done = true
            return Result.success(Data.Builder().putLongArray(KEY_OUTPUT_IDS, outputs.map(ContentUris::parseId).toLongArray()).build())
        } catch (e: NotEnoughSpaceException) {
            return failure(e, e.message!!)
        } catch (e: UnsupportedVideoException) {
            return failure(e, e.message!!)
        } catch (e: SecurityException) {
            return failure(e, "Kein Zugriff mehr auf das Video. Bitte neu auswählen.")
        } catch (e: Exception) { // Muxer, Extractor und MediaStore werfen sehr verschiedene Fehler
            return failure(e, "Der Export ist fehlgeschlagen.")
        } finally {
            if (!done) outputs.forEach { runCatching { resolver.delete(it, null, null) } }
        }
    }

    private fun report(progress: Float) {
        if (notification.update(progress.coerceIn(0f, 1f))) {
            setProgressAsync(Data.Builder().putFloat(KEY_PROGRESS, progress).build())
        }
    }

    private fun createOutput(name: String): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Autocutter")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        return resolver.insert(COLLECTION, values)
            ?: throw IOException("MediaStore hat keine Datei angelegt")
    }

    /** Schätzt die Zielgröße aus Dateigröße und Anteil der Laufzeit. */
    private fun checkSpace(source: Uri, exportUs: Long) {
        val size = resolver.openAssetFileDescriptor(source, "r")?.use { it.length } ?: return
        val sourceUs = inputData.getLong(KEY_DURATION, 0)
        if (size <= 0 || sourceUs <= 0) return
        val needed = (size.toDouble() * exportUs / sourceUs * 1.1).toLong() + 50_000_000
        val free = StatFs(Environment.getExternalStorageDirectory().path).availableBytes
        if (free < needed) {
            throw NotEnoughSpaceException("Zu wenig Speicherplatz: etwa ${megabytes(needed)} nötig, ${megabytes(free)} frei.")
        }
    }

    private fun megabytes(bytes: Long) = "%,d MB".format(bytes / 1_000_000)

    private fun failure(e: Exception, message: String): Result {
        Log.e("Autocutter", "Export fehlgeschlagen", e)
        return Result.failure(Data.Builder().putString(KEY_ERROR, message).build())
    }

    private class NotEnoughSpaceException(message: String) : IOException(message)

    companion object {
        const val NAME = "export"
        const val KEY_PROGRESS = "progress"
        const val KEY_ERROR = "error"
        const val KEY_OUTPUT_IDS = "outputs"

        /** WorkManager erlaubt nur 10 KB Eingabedaten. */
        const val MAX_SEGMENTS = 500
        private const val KEY_URI = "uri"
        private const val KEY_NAME = "name"
        private const val KEY_MODE = "mode"
        private const val KEY_STARTS = "starts"
        private const val KEY_ENDS = "ends"
        private const val KEY_DURATION = "duration"

        private val COLLECTION = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

        fun outputUris(result: Data): List<Uri> =
            result.getLongArray(KEY_OUTPUT_IDS).orEmpty().map { ContentUris.withAppendedId(COLLECTION, it) }

        private fun LongArray?.orEmpty() = this ?: LongArray(0)

        fun request(uri: Uri, baseName: String, durationUs: Long, segments: List<Segment>, mode: ExportMode): OneTimeWorkRequest =
            OneTimeWorkRequest.Builder(ExportWorker::class.java)
                .setInputData(
                    Data.Builder()
                        .putString(KEY_URI, uri.toString())
                        .putString(KEY_NAME, baseName)
                        .putString(KEY_MODE, mode.name)
                        .putLong(KEY_DURATION, durationUs)
                        .putLongArray(KEY_STARTS, segments.map { it.startUs }.toLongArray())
                        .putLongArray(KEY_ENDS, segments.map { it.endUs }.toLongArray())
                        .build(),
                )
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build()
    }
}
