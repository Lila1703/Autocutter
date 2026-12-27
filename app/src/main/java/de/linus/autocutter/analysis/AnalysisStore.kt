package de.linus.autocutter.analysis

import android.content.Context
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

/** Keeps motion curves in the app cache so a video only has to be analyzed once. */
class AnalysisStore(context: Context) {
    private val dir = File(context.cacheDir, "analysis")

    fun save(key: String, curve: MotionCurve) {
        dir.mkdirs()
        val temp = File(dir, "$key.tmp")
        DataOutputStream(temp.outputStream().buffered()).use { out ->
            out.writeInt(VERSION)
            out.writeLong(curve.durationUs)
            out.writeInt(curve.timesUs.size)
            for (i in curve.timesUs.indices) {
                out.writeLong(curve.timesUs[i])
                out.writeFloat(curve.scores[i])
            }
        }
        temp.renameTo(file(key))
    }

    fun load(key: String): MotionCurve? = runCatching {
        DataInputStream(file(key).inputStream().buffered()).use { input ->
            if (input.readInt() != VERSION) return null
            val duration = input.readLong()
            val n = input.readInt()
            val times = LongArray(n)
            val scores = FloatArray(n)
            for (i in 0 until n) {
                times[i] = input.readLong()
                scores[i] = input.readFloat()
            }
            MotionCurve(duration, times, scores)
        }
    }.getOrNull()

    private fun file(key: String) = File(dir, "$key.curve")

    private companion object {
        /** Increase when the scoring changes; old curves are then discarded. */
        const val VERSION = 1
    }
}
