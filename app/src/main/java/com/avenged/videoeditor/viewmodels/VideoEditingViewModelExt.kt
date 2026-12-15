package com.avenged.videoeditor.viewmodels

import android.net.Uri
import com.avenged.videoeditor.models.EditOperation
import com.avenged.videoeditor.models.TextPosition
import com.avenged.videoeditor.commands.*
import com.avenged.videoeditor.models.id

fun VideoEditingViewModel.updateMainVideoTrim(startMs: Long, endMs: Long) {
    executeCommand(ReplaceUniqueOperationCommand(EditOperation.Trim(startMs, endMs), "Trim Video"))
}

fun VideoEditingViewModel.updateMainVideoSpeed(speed: Float, proxyUri: Uri?) {
    executeCommand(ReplaceUniqueOperationCommand(EditOperation.SpeedMain(speed, proxyUri), "Change Speed"))
}

fun VideoEditingViewModel.updateMainVideoReverse(isReversed: Boolean, proxyUri: Uri?) {
    executeCommand(ReplaceUniqueOperationCommand(EditOperation.ReverseMain(isReversed, proxyUri), "Reverse Video"))
}

fun VideoEditingViewModel.updateMainVideoMirror(isMirrored: Boolean) {
    executeCommand(ReplaceUniqueOperationCommand(EditOperation.MirrorMain(isMirrored), "Mirror Video"))
}

fun VideoEditingViewModel.toggleMergeItemMirror(index: Int) {
    executeCommand(MutateListCommand("Mirror Clip") { ops ->
        val mergeIdx = ops.indexOfFirst { it is EditOperation.Merge }
        if (mergeIdx != -1) {
            val mergeOp = ops[mergeIdx] as EditOperation.Merge
            val items = mergeOp.items.toMutableList()
            if (index >= 0 && index < items.size) {
                items[index] = items[index].copy(isMirrored = !items[index].isMirrored)
            }
            val newOps = ops.toMutableList()
            newOps[mergeIdx] = mergeOp.copy(items = items)
            newOps
        } else ops
    })
}

fun VideoEditingViewModel.addCropOperation(
    aspectRatio: String, xFraction: Float = 0f, yFraction: Float = 0f,
    wFraction: Float = 1f, hFraction: Float = 1f
) {
    executeCommand(ReplaceUniqueOperationCommand(
        EditOperation.Crop(aspectRatio, xFraction, yFraction, wFraction, hFraction),
        "Crop Video"
    ))
}

fun VideoEditingViewModel.updateCanvasBackgroundOperation(
    type: EditOperation.CanvasBackground.BackgroundType, colorHex: String = "#000000",
    imageUri: Uri? = null, blurRadius: Int = 20
) {
    executeCommand(ReplaceUniqueOperationCommand(
        EditOperation.CanvasBackground(type, colorHex, imageUri, blurRadius),
        "Set Canvas Background"
    ))
}

fun VideoEditingViewModel.addTextOperation(
    text: String, fontSize: Int, position: String, relativeX: Float? = null,
    relativeY: Float? = null, color: String = "#FFFFFF", startTimeMs: Long? = null,
    endTimeMs: Long? = null, fontPath: String? = null, opacity: Float = 1.0f,
    borderThickness: Int = 0, borderColor: String = "#000000", textAlign: String = "center",
    letterSpacing: Float = 0f, lineSpacing: Float = 0f
) {
    executeCommand(AddOperationCommand(EditOperation.AddText(
        text, fontSize, TextPosition.fromLabel(position), relativeX, relativeY, color, startTimeMs,
        endTimeMs, fontPath = fontPath, opacity = opacity, borderThickness = borderThickness,
        borderColor = borderColor, textAlign = textAlign, letterSpacing = letterSpacing, lineSpacing = lineSpacing
    ), "Add Text"))
}

/** Update trim bounds by persistent clip identity, independent of timeline position. */
fun VideoEditingViewModel.updateClipTrimById(clipId: String, startMs: Long, endMs: Long) {
    val projectNow = project.value ?: return
    if (clipId == projectNow.mainClipId) {
        updateMainVideoTrim(startMs, endMs)
        return
    }
    executeCommand(MutateListCommand("Trim Clip") { ops ->
        val mergeIdx = ops.indexOfFirst { it is EditOperation.Merge }
        if (mergeIdx < 0) return@MutateListCommand ops
        val mergeOp = ops[mergeIdx] as EditOperation.Merge
        val items = mergeOp.items.toMutableList()
        val itemIdx = items.indexOfFirst { it.clipId == clipId }
        if (itemIdx >= 0) {
            items[itemIdx] = items[itemIdx].copy(
                trimStartMs = startMs.coerceIn(0L, items[itemIdx].durationMs),
                trimEndMs = endMs.coerceIn(startMs.coerceIn(0L, items[itemIdx].durationMs), items[itemIdx].durationMs)
            )
        }
        val updated = ops.toMutableList()
        updated[mergeIdx] = mergeOp.copy(items = items)
        updated
    })
}

fun VideoEditingViewModel.updateMergeItemTrim(index: Int, startMs: Long, endMs: Long) {
    executeCommand(MutateListCommand("Trim Clip") { ops ->
        val mergeIdx = ops.indexOfFirst { it is EditOperation.Merge }
        if (mergeIdx != -1) {
            val mergeOp = ops[mergeIdx] as EditOperation.Merge
            val items = mergeOp.items.toMutableList()
            if (index >= 0 && index < items.size) {
                items[index] = items[index].copy(trimStartMs = startMs, trimEndMs = endMs)
            }
            val newOps = ops.toMutableList()
            newOps[mergeIdx] = mergeOp.copy(items = items)
            newOps
        } else ops
    })
}

fun VideoEditingViewModel.addMergeOperation(items: List<EditOperation.MergeItem>) {
    executeCommand(MutateListCommand("Merge Videos") { ops ->
        val existingIdx = ops.indexOfFirst { it is EditOperation.Merge }
        val newOps = ops.toMutableList()
        if (existingIdx != -1) {
            val existing = newOps[existingIdx] as EditOperation.Merge
            newOps[existingIdx] = existing.copy(items = existing.items + items)
        } else {
            newOps.add(EditOperation.Merge(items))
        }
        newOps
    })
}

fun VideoEditingViewModel.addTransitionOperation(
    index: Int,
    type: String,
    durationMs: Long = 1000L,
    leftClipId: String? = null,
    rightClipId: String? = null
) {
    executeCommand(MutateListCommand("Add Transition") { ops ->
        val existingIdx = ops.indexOfFirst {
            it is EditOperation.Transition && if (leftClipId != null && rightClipId != null &&
                it.leftClipId != null && it.rightClipId != null) {
                it.leftClipId == leftClipId && it.rightClipId == rightClipId
            } else it.index == index
        }
        val newOps = ops.toMutableList()
        val newOp = EditOperation.Transition(
            index = index, type = type, durationMs = durationMs,
            leftClipId = leftClipId, rightClipId = rightClipId
        )
        if (existingIdx != -1) newOps[existingIdx] = newOp else newOps.add(newOp)
        newOps
    })
}

fun VideoEditingViewModel.updateSequenceOrder(orderedItems: List<EditOperation.MergeItem>) {
    val currentProject = project.value ?: return
    val orderedIds = orderedItems.map { it.clipId }.distinct()
    val expectedIds = buildList {
        add(currentProject.mainClipId)
        currentProject.operations.filterIsInstance<EditOperation.Merge>()
            .flatMap { it.items }
            .forEach { add(it.clipId) }
    }.distinct()
    // Reject incomplete/foreign orders rather than silently dropping clips.
    if (orderedIds.size != expectedIds.size || orderedIds.toSet() != expectedIds.toSet()) return
    // Bind legacy index-based transitions to the adjacent clip identities from the
    // PREVIOUS order before persisting the new order. This prevents transitions
    // silently jumping to a different pair after a reorder.
    val importedIds = currentProject.operations.filterIsInstance<EditOperation.Merge>()
        .flatMap { it.items }.map { it.clipId }
    val previousOrder = currentProject.sequenceOrder?.takeIf { it.isNotEmpty() }
        ?: (listOf(currentProject.mainClipId) + importedIds)
    val migratedTransitions = currentProject.operations
        .filterIsInstance<EditOperation.Transition>()
        .map { transition ->
            if (transition.leftClipId != null && transition.rightClipId != null) transition
            else {
                val leftId = previousOrder.getOrNull(transition.index)
                val rightId = previousOrder.getOrNull(transition.index + 1)
                if (leftId != null && rightId != null)
                    transition.copy(leftClipId = leftId, rightClipId = rightId)
                else transition
            }
        }
    // Keep MergeItems intact; only bind legacy transitions and update order metadata.
    setSequenceOrderMetadata(orderedIds, migratedTransitions)
}

fun VideoEditingViewModel.removeMergeVideo(index: Int) {
    executeCommand(MutateListCommand("Remove Clip") { ops ->
        val mergeIdx = ops.indexOfFirst { it is EditOperation.Merge }
        if (mergeIdx != -1) {
            val mergeOp = ops[mergeIdx] as EditOperation.Merge
            val items = mergeOp.items.toMutableList()
            if (index >= 0 && index < items.size) {
                items.removeAt(index)
            }
            val newOps = ops.toMutableList()
            if (items.isEmpty()) {
                newOps.removeAt(mergeIdx)
            } else {
                newOps[mergeIdx] = mergeOp.copy(items = items)
            }
            newOps
        } else ops
    })
}

/** Resolve a current timeline slot to the persistent clip identity. */
private fun VideoEditingViewModel.clipIdAtTimelineIndex(index: Int): String? {
    val current = project.value ?: return null
    val imported = current.operations.filterIsInstance<EditOperation.Merge>().flatMap { it.items }
    val fallbackOrder = listOf(current.mainClipId) + imported.map { it.clipId }
    val order = current.sequenceOrder?.takeIf { it.isNotEmpty() } ?: fallbackOrder
    return order.getOrNull(index)
}

fun VideoEditingViewModel.toggleMuteClip(index: Int) {
    val targetClipId = clipIdAtTimelineIndex(index)
    executeCommand(MutateListCommand("Mute Clip") { ops ->
        val existingIdx = ops.indexOfFirst { it is EditOperation.MuteClip &&
            (if (targetClipId != null) it.clipId == targetClipId else it.index == index) }
        val newOps = ops.toMutableList()
        if (existingIdx != -1) {
            val current = newOps[existingIdx] as EditOperation.MuteClip
            newOps[existingIdx] = current.copy(isMuted = !current.isMuted, clipId = targetClipId ?: current.clipId)
        } else {
            newOps.add(EditOperation.MuteClip(index, true, clipId = targetClipId))
        }
        newOps
    })
}

fun VideoEditingViewModel.setColorFilter(index: Int, filterName: String) {
    val targetClipId = clipIdAtTimelineIndex(index)
    executeCommand(MutateListCommand("Color Filter") { ops ->
        val existingIdx = ops.indexOfFirst { it is EditOperation.ColorFilter &&
            (if (targetClipId != null) it.clipId == targetClipId else it.index == index) }
        val newOps = ops.toMutableList()
        if (existingIdx != -1) newOps[existingIdx] = EditOperation.ColorFilter(index, filterName, clipId = targetClipId)
        else newOps.add(EditOperation.ColorFilter(index, filterName, clipId = targetClipId))
        newOps
    })
}

fun VideoEditingViewModel.updateMergeItemMask(index: Int, maskConfig: EditOperation.MaskConfig) {
    executeCommand(MutateListCommand("Mask Clip") { ops ->
        val newOps = ops.toMutableList()
        if (index == 0) {
            val maskMainIdx = newOps.indexOfFirst { it is EditOperation.MaskMain }
            if (maskMainIdx != -1) {
                newOps[maskMainIdx] = EditOperation.MaskMain(maskConfig)
            } else {
                newOps.add(EditOperation.MaskMain(maskConfig))
            }
        } else {
            val mergeIdx = newOps.indexOfFirst { it is EditOperation.Merge }
            if (mergeIdx != -1) {
                val mergeOp = newOps[mergeIdx] as EditOperation.Merge
                val items = mergeOp.items.toMutableList()
                val targetIndex = index - 1
                if (targetIndex >= 0 && targetIndex < items.size) {
                    items[targetIndex] = items[targetIndex].copy(maskConfig = maskConfig)
                    newOps[mergeIdx] = mergeOp.copy(items = items)
                }
            }
        }
        newOps
    })
}

fun VideoEditingViewModel.addMuteAudioOperation() {
    executeCommand(ReplaceUniqueOperationCommand(EditOperation.MuteAudio(), "Mute Original Audio"))
}

fun VideoEditingViewModel.addBackgroundAudioOperation(
    audioUri: Uri, removeOriginalAudio: Boolean = false, volume: Float = 1.0f,
    internalStartMs: Long = 0L, internalEndMs: Long = -1L, startTimeMs: Long? = null,
    endTimeMs: Long? = null, originalDurationMs: Long = 0L, extractedFromSegmentIndex: Int? = null,
    beats: List<Long> = emptyList(), ducking: Boolean = false, fadeInDurationMs: Long = 0L,
    fadeOutDurationMs: Long = 0L
) {
    executeCommand(AddOperationCommand(EditOperation.AddBackgroundAudio(
        audioUri, removeOriginalAudio, volume, internalStartMs, internalEndMs, startTimeMs,
        endTimeMs, originalDurationMs, extractedFromSegmentIndex, beats, ducking, fadeInDurationMs, fadeOutDurationMs
    ), "Add Background Audio"))
}

fun VideoEditingViewModel.addImageOverlayOperation(
    imageUri: Uri, relativeX: Float, relativeY: Float, relativeWidth: Float, relativeHeight: Float,
    rotationAngle: Float, startTimeMs: Long? = null, endTimeMs: Long? = null, fileDurationMs: Long? = null,
    isLooping: Boolean = true, chromaKeyColor: String? = null, chromaKeySimilarity: Float = 0.1f,
    opacity: Float = 1.0f, isMirrored: Boolean = false, maskConfig: EditOperation.MaskConfig = EditOperation.MaskConfig()
) {
    executeCommand(AddOperationCommand(EditOperation.AddImageOverlay(
        imageUri, relativeX, relativeY, relativeWidth, relativeHeight, rotationAngle, startTimeMs,
        endTimeMs, id = System.nanoTime().toString(), fileDurationMs, isLooping, chromaKeyColor,
        chromaKeySimilarity, opacity, isMirrored, maskConfig = maskConfig
    ), "Add Image Overlay"))
}

fun VideoEditingViewModel.addOperation(operation: EditOperation) {
    executeCommand(AddOperationCommand(operation, "Add Effect"))
}

fun VideoEditingViewModel.updateOperation(updatedOp: EditOperation) {
    executeCommand(UpdateOperationCommand(updatedOp.id, "Modify Effect") { updatedOp })
}

fun VideoEditingViewModel.removeOperation(operationId: String) {
    executeCommand(RemoveOperationCommand(operationId, "Remove Effect"))
}

fun VideoEditingViewModel.deleteOperation(operationId: String) {
    selectOperation(null)
    executeCommand(RemoveOperationCommand(operationId, "Delete Effect"))
}

fun VideoEditingViewModel.clearAllOperations() {
    executeCommand(MutateListCommand("Clear All") { emptyList() })
}

fun VideoEditingViewModel.splitVideoSegment(index: Int, localSplitTimeMs: Long, sourceUri: Uri, sourceDuration: Long) {
    executeCommand(MutateListCommand("Split Clip") { ops ->
        val newOps = ops.toMutableList()
        if (index == 0) {
            val trimIndex = newOps.indexOfFirst { it is EditOperation.Trim }
            val currentTrim = if (trimIndex != -1) newOps[trimIndex] as EditOperation.Trim else EditOperation.Trim(0L, sourceDuration)
            val oldEndMs = currentTrim.endMs
            if (trimIndex != -1) newOps[trimIndex] = currentTrim.copy(endMs = localSplitTimeMs)
            else newOps.add(EditOperation.Trim(0L, localSplitTimeMs))
            
            val speedOp = newOps.filterIsInstance<EditOperation.SpeedMain>().lastOrNull()
            val reverseOp = newOps.filterIsInstance<EditOperation.ReverseMain>().lastOrNull()
            val mirrorOp = newOps.filterIsInstance<EditOperation.MirrorMain>().lastOrNull()
            val maskOp = newOps.filterIsInstance<EditOperation.MaskMain>().lastOrNull()
            
            val speed = speedOp?.speed ?: 1.0f
            val isReversed = reverseOp?.isReversed ?: false
            val isMirrored = mirrorOp?.isMirrored ?: false
            val maskConfig = maskOp?.maskConfig ?: EditOperation.MaskConfig()
            val proxyUri = reverseOp?.proxyUri ?: speedOp?.proxyUri
            
            val mergeIdx = newOps.indexOfFirst { it is EditOperation.Merge }
            val newItem = EditOperation.MergeItem(sourceUri, sourceDuration, trimStartMs = localSplitTimeMs, trimEndMs = oldEndMs, speed = speed, isReversed = isReversed, isMirrored = isMirrored, maskConfig = maskConfig, proxyUri = proxyUri)
            if (mergeIdx != -1) {
                val mergeOp = newOps[mergeIdx] as EditOperation.Merge
                val items = mergeOp.items.toMutableList()
                items.add(0, newItem)
                newOps[mergeIdx] = mergeOp.copy(items = items)
            } else {
                newOps.add(EditOperation.Merge(listOf(newItem)))
            }
        } else {
            val mergeIdx = newOps.indexOfFirst { it is EditOperation.Merge }
            if (mergeIdx != -1) {
                val mergeOp = newOps[mergeIdx] as EditOperation.Merge
                val items = mergeOp.items.toMutableList()
                val targetIndex = index - 1
                if (targetIndex >= 0 && targetIndex < items.size) {
                    val item = items[targetIndex]
                    items[targetIndex] = item.copy(trimEndMs = localSplitTimeMs)
                    items.add(targetIndex + 1, item.copy(trimStartMs = localSplitTimeMs))
                    newOps[mergeIdx] = mergeOp.copy(items = items)
                }
            }
        }
        newOps
    })
}

fun VideoEditingViewModel.deleteSequenceSegment(index: Int) {
    executeCommand(com.avenged.videoeditor.commands.MutateProjectCommand("Delete Segment") { project ->
        val ops = project.operations.toMutableList()
        var newSourceUri = project.sourceUri
        
        if (index == 0) {
            val mergeIdx = ops.indexOfFirst { it is EditOperation.Merge }
            if (mergeIdx != -1) {
                val mergeOp = ops[mergeIdx] as EditOperation.Merge
                val items = mergeOp.items.toMutableList()
                if (items.isNotEmpty()) {
                    val promotedItem = items.removeAt(0)
                    newSourceUri = promotedItem.uri
                    
                    ops.removeAll { it is EditOperation.Trim || it is EditOperation.SpeedMain || it is EditOperation.ReverseMain || it is EditOperation.MirrorMain || it is EditOperation.MaskMain }
                    
                    ops.add(0, EditOperation.Trim(promotedItem.trimStartMs, promotedItem.trimEndMs))
                    if (promotedItem.speed != 1.0f) {
                        ops.add(EditOperation.SpeedMain(promotedItem.speed, promotedItem.proxyUri))
                    }
                    if (promotedItem.isReversed) {
                        ops.add(EditOperation.ReverseMain(true, promotedItem.proxyUri))
                    }
                    if (promotedItem.isMirrored) {
                        ops.add(EditOperation.MirrorMain(true))
                    }
                    if (promotedItem.maskConfig.shape != EditOperation.MaskShape.NONE) {
                        ops.add(EditOperation.MaskMain(promotedItem.maskConfig))
                    }
                    
                    if (items.isEmpty()) {
                        ops.remove(mergeOp)
                    } else {
                        ops[ops.indexOf(mergeOp)] = mergeOp.copy(items = items)
                    }
                }
            }
        } else {
            val mergeIdx = ops.indexOfFirst { it is EditOperation.Merge }
            if (mergeIdx != -1) {
                val mergeOp = ops[mergeIdx] as EditOperation.Merge
                val items = mergeOp.items.toMutableList()
                val targetIdx = index - 1
                if (targetIdx >= 0 && targetIdx < items.size) {
                    items.removeAt(targetIdx)
                    if (items.isEmpty()) {
                        ops.removeAt(mergeIdx)
                    } else {
                        ops[mergeIdx] = mergeOp.copy(items = items)
                    }
                }
            }
        }
        
        project.copy(sourceUri = newSourceUri, operations = ops)
    })
}

fun VideoEditingViewModel.setAdjust(
    index: Int, brightness: Int = 0, contrast: Int = 0, warmth: Int = 0, shadow: Int = 0,
    highlights: Int = 0, saturation: Int = 0, exposure: Int = 0, sharpen: Int = 0, vignette: Int = 0
) {
    val targetClipId = clipIdAtTimelineIndex(index)
    executeCommand(MutateListCommand("Adjust Visuals") { ops ->
        val existingIdx = ops.indexOfFirst { it is EditOperation.Adjust &&
            (if (targetClipId != null) it.clipId == targetClipId else it.index == index) }
        val newOp = EditOperation.Adjust(index, brightness, contrast, warmth, shadow, highlights, saturation, exposure, sharpen, vignette, clipId = targetClipId)
        val newOps = ops.toMutableList()
        if (existingIdx != -1) {
            if (newOp.isDefault()) newOps.removeAt(existingIdx) else newOps[existingIdx] = newOp
        } else if (!newOp.isDefault()) {
            newOps.add(newOp)
        }
        newOps
    })
}

fun VideoEditingViewModel.moveOverlayOperation(id: String, moveUp: Boolean) {
    executeCommand(MutateListCommand("Reorder Layers") { ops ->
        val newOps = ops.toMutableList()
        val targetIndex = newOps.indexOfFirst {
            (it is EditOperation.AddText && it.id == id) ||
            (it is EditOperation.AddImageOverlay && it.id == id)
        }
        
        if (targetIndex != -1) {
            val overlayIndices = newOps.indices.filter { idx ->
                val op = newOps[idx]
                op is EditOperation.AddText || op is EditOperation.AddImageOverlay
            }
            
            val relativeIdx = overlayIndices.indexOf(targetIndex)
            if (relativeIdx != -1) {
                if (moveUp && relativeIdx < overlayIndices.size - 1) {
                    val swapWithGlobalIdx = overlayIndices[relativeIdx + 1]
                    val temp = newOps[targetIndex]
                    newOps[targetIndex] = newOps[swapWithGlobalIdx]
                    newOps[swapWithGlobalIdx] = temp
                } else if (!moveUp && relativeIdx > 0) {
                    val swapWithGlobalIdx = overlayIndices[relativeIdx - 1]
                    val temp = newOps[targetIndex]
                    newOps[targetIndex] = newOps[swapWithGlobalIdx]
                    newOps[swapWithGlobalIdx] = temp
                }
            }
        }
        newOps
    })
}

fun VideoEditingViewModel.setScrubProxyUri(dependencyId: String, proxyUri: Uri) {
    executeCommand(MutateProjectCommand("Proxy Generated") { project ->
        if (dependencyId == "primary") {
            project.copy(scrubProxyUri = proxyUri)
        } else if (dependencyId.startsWith("merge_")) {
            val parts = dependencyId.split("_")
            if (parts.size >= 3) {
                val operationId = parts[1]
                val mergeIndex = parts[2].toIntOrNull() ?: -1
                
                val newOps = project.operations.map { op ->
                    if (op is EditOperation.Merge && op.id == operationId) {
                        val newItems = op.items.toMutableList()
                        if (mergeIndex in newItems.indices) {
                            newItems[mergeIndex] = newItems[mergeIndex].copy(scrubProxyUri = proxyUri)
                        }
                        op.copy(items = newItems)
                    } else op
                }
                project.copy(operations = newOps)
            } else project
        } else {
            project
        }
    })
}
