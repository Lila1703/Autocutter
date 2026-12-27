package de.linus.autocutter.analysis

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequest
import androidx.work.OutOfQuotaPolicy
import androidx.work.Worker
import androidx.work.WorkerParameters
import de.linus.autocutter.ProgressNotification
import java.io.IOException

class AnalysisWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    private val notification = ProgressNotification(context, id, "Video wird analysiert", 1)

    override fun getForegroundInfo(): ForegroundInfo = notification.foregroundInfo()

    override fun doWork(): Result {
        val uri = Uri.parse(inputData.getString(KEY_URI))
        val key = inputData.getString(KEY_CACHE)!!
        return try {
            setForegroundAsync(getForegroundInfo()).get()
            val video = FrameSampler(applicationContext).sample(uri, ::isStopped) { progress ->
                if (notification.update(progress)) {
                    setProgressAsync(Data.Builder().putFloat(KEY_PROGRESS, progress).build())
                }
            } ?: return Result.failure()
            AnalysisStore(applicationContext).save(key, MotionScorer.score(video.frames, video.durationUs))
            Result.success()
        } catch (e: IOException) {
            failure(e, (e as? UnsupportedVideoException)?.message ?: "Das Video konnte nicht gelesen werden.")
        } catch (e: SecurityException) {
            failure(e, "Kein Zugriff mehr auf das Video. Bitte neu auswählen.")
        } catch (e: OutOfMemoryError) {
            failure(e, "Zu wenig Arbeitsspeicher für dieses Video.")
        }
    }

    private fun failure(e: Throwable, message: String): Result {
        Log.e("Autocutter", "Analyse fehlgeschlagen", e)
        return Result.failure(Data.Builder().putString(KEY_ERROR, message).build())
    }

    companion object {
        const val NAME = "analysis"
        const val KEY_PROGRESS = "progress"
        const val KEY_ERROR = "error"
        private const val KEY_URI = "uri"
        private const val KEY_CACHE = "cache"

        fun request(uri: Uri, cacheKey: String): OneTimeWorkRequest =
            OneTimeWorkRequest.Builder(AnalysisWorker::class.java)
                .setInputData(Data.Builder().putString(KEY_URI, uri.toString()).putString(KEY_CACHE, cacheKey).build())
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build()
    }
}
