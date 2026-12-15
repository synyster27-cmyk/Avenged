package com.avenged.videoeditor.utils

import android.net.Uri
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonDeserializationContext
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonPrimitive
import com.google.gson.JsonParser
import com.google.gson.JsonSerializationContext
import com.google.gson.JsonSerializer
import com.avenged.videoeditor.models.EditOperation
import com.avenged.videoeditor.models.EditRecipe
import android.content.Context
import java.io.File
import java.lang.reflect.Type

object ProjectSerializer {

    private val uriSerializer = object : JsonSerializer<Uri>, JsonDeserializer<Uri> {
        override fun serialize(src: Uri, typeOfSrc: Type, context: JsonSerializationContext): JsonElement {
            return JsonPrimitive(src.toString())
        }

        override fun deserialize(json: JsonElement, typeOfT: Type, context: JsonDeserializationContext): Uri {
            return Uri.parse(json.asString)
        }
    }

    private val baseGson: Gson by lazy {
        GsonBuilder()
            .registerTypeAdapter(Uri::class.java, uriSerializer)
            .create()
    }

    private val editOperationSerializer = object : JsonSerializer<EditOperation>, JsonDeserializer<EditOperation> {
        override fun serialize(src: EditOperation, typeOfSrc: Type, context: JsonSerializationContext): JsonElement {
            val element = baseGson.toJsonTree(src)
            if (element is JsonObject) {
                element.addProperty("type", src.javaClass.simpleName)
                element.addProperty("operationType", src.javaClass.simpleName)
            }
            return element
        }

        override fun deserialize(json: JsonElement, typeOfT: Type, context: JsonDeserializationContext): EditOperation {
            val jsonObject = json.asJsonObject
            
            var opTypeStr = jsonObject.get("operationType")?.asString
            if (opTypeStr == null) {
                val typeVal = jsonObject.get("type")?.asString
                val validClasses = setOf("Trim", "SpeedMain", "ReverseMain", "MirrorMain", "Crop", "AddText", "Merge", "MaskMain", "MuteAudio", "Transition", "MuteClip", "ColorFilter", "AddBackgroundAudio", "AddImageOverlay", "AddSubtitles", "Adjust", "CanvasBackground")
                
                if (typeVal != null && validClasses.contains(typeVal)) {
                    opTypeStr = typeVal
                } else {
                    if (jsonObject.has("durationMs") && jsonObject.has("index") && !jsonObject.has("items")) {
                        opTypeStr = "Transition"
                    } else if (jsonObject.has("colorHex") && jsonObject.has("blurRadius")) {
                        opTypeStr = "CanvasBackground"
                    } else {
                        opTypeStr = typeVal
                    }
                }
            }
            
            val type = opTypeStr ?: throw JsonParseException("Missing type property in EditOperation")
            
            if (type == "Transition") {
                val t = jsonObject.get("type")?.asString
                if (t != null && t != "Transition") {
                     jsonObject.addProperty("transitionType", t)
                } else if (!jsonObject.has("transitionType")) {
                     jsonObject.addProperty("transitionType", "fade")
                }
            } else if (type == "CanvasBackground") {
                val t = jsonObject.get("type")?.asString
                if (t != null && t != "CanvasBackground") {
                     jsonObject.addProperty("backgroundType", t)
                } else if (!jsonObject.has("backgroundType")) {
                     jsonObject.addProperty("backgroundType", "COLOR")
                }
            }
            
            val clazz = when (type) {
                "Trim" -> EditOperation.Trim::class.java
                "SpeedMain" -> EditOperation.SpeedMain::class.java
                "ReverseMain" -> EditOperation.ReverseMain::class.java
                "MirrorMain" -> EditOperation.MirrorMain::class.java
                "Crop" -> EditOperation.Crop::class.java
                "AddText" -> EditOperation.AddText::class.java
                "Merge" -> EditOperation.Merge::class.java
                "MaskMain" -> EditOperation.MaskMain::class.java
                "MuteAudio" -> EditOperation.MuteAudio::class.java
                "Transition" -> EditOperation.Transition::class.java
                "MuteClip" -> EditOperation.MuteClip::class.java
                "ColorFilter" -> EditOperation.ColorFilter::class.java
                "AddBackgroundAudio" -> EditOperation.AddBackgroundAudio::class.java
                "AddImageOverlay" -> EditOperation.AddImageOverlay::class.java
                "AddSubtitles" -> EditOperation.AddSubtitles::class.java
                "Adjust" -> EditOperation.Adjust::class.java
                "CanvasBackground" -> EditOperation.CanvasBackground::class.java
                else -> null
            }

            if (clazz == null) {
                android.util.Log.w("ProjectSerializer", "Skipping unknown or unsupported EditOperation type: $type")
                return EditOperation.MuteAudio("skipped_unknown_$type")
            }
            
            return try {
                baseGson.fromJson(jsonObject, clazz)
            } catch (e: Exception) {
                android.util.Log.w("ProjectSerializer", "Failed to deserialize operation $type: ${e.message}")
                EditOperation.MuteAudio("skipped_failed_$type")
            }
        }
    }

    val gson: Gson = GsonBuilder()
        .registerTypeAdapter(Uri::class.java, uriSerializer)
        .registerTypeHierarchyAdapter(EditOperation::class.java, editOperationSerializer)
        .create()
        
    fun serialize(recipe: EditRecipe): String {
        return gson.toJson(recipe)
    }
    
    /**
     * Adds stable clip IDs to projects saved by older app versions. Gson does not
     * apply Kotlin constructor defaults when a JSON field is absent, so migration
     * must happen before deserialization.
     */
    private fun migrateLegacyClipIds(json: String): String {
        val root = JsonParser.parseString(json).asJsonObject
        if (!root.has("mainClipId") || root.get("mainClipId").isJsonNull ||
            root.get("mainClipId").asString.isBlank()) {
            root.addProperty("mainClipId", java.util.UUID.randomUUID().toString())
        }

        val operations = root.getAsJsonArray("operations")
        operations?.forEach { operationElement ->
            if (!operationElement.isJsonObject) return@forEach
            val operation = operationElement.asJsonObject
            val operationType = operation.get("operationType")?.asString
                ?: operation.get("type")?.asString
            if (operationType != "Merge") return@forEach

            operation.getAsJsonArray("items")?.forEach { itemElement ->
                if (!itemElement.isJsonObject) return@forEach
                val item = itemElement.asJsonObject
                if (!item.has("clipId") || item.get("clipId").isJsonNull ||
                    item.get("clipId").asString.isBlank()) {
                    item.addProperty("clipId", java.util.UUID.randomUUID().toString())
                }
            }
        }
        return root.toString()
    }

    fun deserialize(json: String): EditRecipe {
        val recipe = gson.fromJson(migrateLegacyClipIds(json), EditRecipe::class.java)
        val sanitizedOps = recipe.operations.filterNot {
            it is EditOperation.MuteAudio && (it.id.startsWith("skipped_unknown_") || it.id.startsWith("skipped_failed_"))
        }
        return recipe.copy(operations = sanitizedOps)
    }

    fun deserialize(reader: java.io.Reader): EditRecipe = deserialize(reader.readText())
}

/** Internal autosave for the most recent editing session. The SAF .lcprj export remains available. */
object ProjectDraftStore {
    private const val DRAFT_FILE = "latest_edit.lcprj"
    private const val BACKUP_FILE = "$DRAFT_FILE.bak"
    private const val TEMP_FILE = "$DRAFT_FILE.tmp"

    fun draftFile(context: Context): File = File(File(context.filesDir, "project_drafts").apply { mkdirs() }, DRAFT_FILE)

    /** Writes a complete checkpoint before replacing the last known-good draft. */
    @Synchronized
    fun save(context: Context, recipe: EditRecipe): Boolean {
        return try {
            val target = draftFile(context)
            val directory = target.parentFile ?: return false
            if (!directory.exists() && !directory.mkdirs()) return false
            val temp = File(directory, TEMP_FILE)
            val backup = File(directory, BACKUP_FILE)
            val bytes = ProjectSerializer.serialize(recipe).toByteArray(Charsets.UTF_8)
            java.io.FileOutputStream(temp).use { output ->
                output.write(bytes)
                output.flush()
                output.fd.sync()
            }
            // Keep the previous valid checkpoint until the new one is safely written.
            if (target.exists()) {
                if (backup.exists() && !backup.delete()) return false
                if (!target.renameTo(backup)) return false
            }
            if (!temp.renameTo(target)) {
                if (!target.exists() && backup.exists()) backup.renameTo(target)
                return false
            }
            backup.delete()
            true
        } catch (_: Exception) { false }
    }

    @Synchronized
    fun load(context: Context): EditRecipe? {
        val directory = draftFile(context).parentFile ?: return null
        val primary = File(directory, DRAFT_FILE)
        val backup = File(directory, BACKUP_FILE)
        fun read(file: File): EditRecipe? = try {
            if (!file.isFile || file.length() == 0L) null
            else ProjectSerializer.deserialize(file.readText(Charsets.UTF_8))
        } catch (_: Exception) { null }

        val current = read(primary)
        if (current != null) return current
        val previous = read(backup)
        if (previous != null) {
            // Restore the last known-good checkpoint after an interrupted write.
            val temp = File(directory, TEMP_FILE)
            temp.delete()
            backup.copyTo(primary, overwrite = true)
            return previous
        }
        return null
    }

    @Synchronized
    fun clear(context: Context) {
        val directory = draftFile(context).parentFile ?: return
        File(directory, DRAFT_FILE).delete()
        File(directory, BACKUP_FILE).delete()
        File(directory, TEMP_FILE).delete()
    }
}

