package com.avenged.videoeditor.utils

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.Log
import com.avenged.videoeditor.services.FFmpegRenderEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Converts downloads that use codecs the editor may not handle (VP9, AV1, HEVC, Opus)
 * to H.264/AAC. Files that are already compatible are returned untouched.
 */
object MediaNormalizer {
    private const val TAG = "MediaNormalizer"

    suspend fun normalize(context: Context, input: File): File = withContext(Dispatchers.IO) {
        if (!needsConversion(input)) return@withContext input

        val output = File(context.cacheDir, "normalized_${System.nanoTime()}.mp4")
        val command = "-y -i \"${input.absolutePath}\" -map 0:v:0 -map 0:a:0? " +
            "-vf \"scale=trunc(iw/2)*2:trunc(ih/2)*2\" -c:v libx264 -preset veryfast -crf 20 " +
            "-pix_fmt yuv420p -c:a aac -b:a 192k -movflags +faststart \"${output.absolutePath}\""
        val result = FFmpegRenderEngine(context).executeCommand(command)

        if (result is FFmpegRenderEngine.RenderResult.Success && output.length() > 0L) {
            output
        } else {
            Log.e(TAG, "Conversion failed, keeping the original file")
            output.delete()
            input
        }
    }

    private fun needsConversion(file: File): Boolean {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(file.absolutePath)
            val types = (0 until extractor.trackCount)
                .mapNotNull { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) }
            val video = types.firstOrNull { it.startsWith("video/") }
            val audio = types.firstOrNull { it.startsWith("audio/") }
            video != null && (video != "video/avc" || (audio != null && audio != "audio/mp4a-latm"))
        } catch (e: Exception) {
            // Android cannot even read it, so let FFmpeg try.
            Log.w(TAG, "Could not inspect ${file.name}: ${e.message}")
            file.extension.lowercase() in listOf("mp4", "mov", "webm", "mkv")
        } finally {
            extractor.release()
        }
    }
}
