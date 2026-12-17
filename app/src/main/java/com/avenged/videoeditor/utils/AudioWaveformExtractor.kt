package com.avenged.videoeditor.utils

import android.content.Context
import android.util.Log
import com.antonkarpenko.ffmpegkit.FFmpegKit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.BufferedInputStream
import java.io.FileInputStream

object AudioWaveformExtractor {

    /**
     * Extracts an audio waveform from a video or audio file using FFmpeg.
     * @param videoPath The absolute path to the media file.
     * @param targetSamples The number of data points (amplitudes) to generate (e.g. 500 for a detailed wave).
     * @return A FloatArray of normalized amplitudes (0.0 to 1.0), or null if extraction failed.
     */
    suspend fun extractWaveform(context: Context, videoPath: String, targetSamples: Int = 300): FloatArray? = withContext(Dispatchers.IO) {
        val pcmFile = File(context.cacheDir, "temp_waveform_${System.currentTimeMillis()}.pcm")
        
        try {
            // Extract audio as 16-bit PCM at a low sample rate (8000Hz is plenty for visualization)
            // -vn ignores video, -ac 1 means mono, -ar 8000 means 8000Hz, -f s16le means signed 16-bit little endian
            val command = "-y -i \"$videoPath\" -vn -ac 1 -ar 8000 -f s16le \"${pcmFile.absolutePath}\""
            
            val session = FFmpegKit.execute(command)
            if (!session.returnCode.isValueSuccess) {
                Log.e("AudioWaveformExtractor", "FFmpeg failed to extract PCM: ${session.failStackTrace}")
                return@withContext null
            }
            
            if (!pcmFile.exists() || pcmFile.length() == 0L) {
                return@withContext null
            }
            
            // Stream the PCM file instead of loading it all into memory. This keeps
            // waveform extraction safe for long source videos on mobile devices.
            val totalSamples = (pcmFile.length() / 2L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            if (totalSamples <= 0) return@withContext null

            val result = FloatArray(targetSamples)
            val maxPerBucket = FloatArray(targetSamples)
            val buffer = ByteArray(64 * 1024)
            var sampleIndex = 0
            var pendingLowByte = -1
            BufferedInputStream(FileInputStream(pcmFile)).use { input ->
                while (true) {
                    val count = input.read(buffer)
                    if (count <= 0) break
                    var offset = 0
                    if (pendingLowByte >= 0 && count > 0) {
                        val value = ((buffer[0].toInt() shl 8) or pendingLowByte) and 0xFFFF
                        val bucket = ((sampleIndex.toLong() * targetSamples) / totalSamples).toInt().coerceIn(0, targetSamples - 1)
                        maxPerBucket[bucket] = maxOf(maxPerBucket[bucket], kotlin.math.abs(value.toShort().toFloat()))
                        sampleIndex++
                        offset = 1
                        pendingLowByte = -1
                    }
                    while (offset + 1 < count) {
                        val low = buffer[offset].toInt() and 0xFF
                        val high = buffer[offset + 1].toInt()
                        val value = ((high shl 8) or low).toShort().toFloat()
                        val bucket = ((sampleIndex.toLong() * targetSamples) / totalSamples).toInt().coerceIn(0, targetSamples - 1)
                        maxPerBucket[bucket] = maxOf(maxPerBucket[bucket], kotlin.math.abs(value))
                        sampleIndex++
                        offset += 2
                    }
                    if (offset < count) pendingLowByte = buffer[offset].toInt() and 0xFF
                }
            }

            var maxGlobalAmp = 0f
            for (i in 0 until targetSamples) {
                result[i] = maxPerBucket[i]
                if (result[i] > maxGlobalAmp) maxGlobalAmp = result[i]
            }
            if (maxGlobalAmp > 0f) {
                for (i in result.indices) result[i] /= maxGlobalAmp
            }

            return@withContext result
            
        } catch (e: Exception) {
            Log.e("AudioWaveformExtractor", "Error processing waveform", e)
            return@withContext null
        } finally {
            if (pcmFile.exists()) {
                pcmFile.delete()
            }
        }
    }
}
