package com.avenged.videoeditor.models

/**
 * Non-destructive split and ripple delete, keyed by stable clip ID.
 * The main clip lives in Trim/SpeedMain/... operations; all other clips live in Merge.
 */
object SequenceEditor {
    /** Shortest segment a split may create, in timeline time. */
    const val MIN_SEGMENT_MS = 100L

    fun canSplit(clip: EditOperation.MergeItem, offsetMs: Long): Boolean =
        // Proxy files (speed/reverse renders) start at 0 and cannot be sliced in preview.
        clip.proxyUri == null && !clip.isReversed &&
            offsetMs >= MIN_SEGMENT_MS && clip.trimmedDurationMs - offsetMs >= MIN_SEGMENT_MS

    /**
     * @param clips current timeline, in display order
     * @param offsetMs playhead position relative to the start of clips[index], in timeline time
     */
    fun split(
        project: VideoProject,
        clips: List<EditOperation.MergeItem>,
        index: Int,
        offsetMs: Long
    ): VideoProject {
        val clip = clips.getOrNull(index) ?: return project
        if (!canSplit(clip, offsetMs)) return project

        // Timeline time -> source time.
        val cut = clip.trimStartMs + (offsetMs * clip.speed).toLong()
        val right = clip.copy(trimStartMs = cut, clipId = java.util.UUID.randomUUID().toString())

        val ops = bindToClipIds(project.operations, clips).toMutableList()
        if (clip.clipId == project.mainClipId) {
            val trim = EditOperation.Trim(clip.trimStartMs, cut)
            val trimIndex = ops.indexOfFirst { it is EditOperation.Trim }
            ops.removeAll { it is EditOperation.Trim }
            ops.add(if (trimIndex >= 0) trimIndex else 0, trim)
        }

        val mergeIndex = ops.indexOfFirst { it is EditOperation.Merge }
        val merge = ops.getOrNull(mergeIndex) as? EditOperation.Merge
        val items = merge?.items.orEmpty().toMutableList()
        val itemIndex = items.indexOfFirst { it.clipId == clip.clipId }
        if (itemIndex >= 0) {
            items[itemIndex] = clip.copy(trimEndMs = cut)
            items.add(itemIndex + 1, right)
        } else {
            items.add(0, right)
        }
        if (merge != null) ops[mergeIndex] = merge.copy(items = items)
        else ops.add(EditOperation.Merge(items))

        // The right half inherits the clip's mute, filter and adjustments.
        val inherited = ops.mapNotNull<EditOperation, EditOperation> { op ->
            when {
                op is EditOperation.MuteClip && op.clipId == clip.clipId ->
                    op.copy(clipId = right.clipId, id = java.util.UUID.randomUUID().toString())
                op is EditOperation.ColorFilter && op.clipId == clip.clipId ->
                    op.copy(clipId = right.clipId, id = java.util.UUID.randomUUID().toString())
                op is EditOperation.Adjust && op.clipId == clip.clipId ->
                    op.copy(clipId = right.clipId, id = java.util.UUID.randomUUID().toString())
                else -> null
            }
        }
        ops.addAll(inherited)

        // An outgoing transition now belongs to the right half.
        val moved = ops.map { op ->
            if (op is EditOperation.Transition && op.leftClipId == clip.clipId)
                op.copy(leftClipId = right.clipId) else op
        }

        val order = clips.map { it.clipId }.toMutableList()
        order.add(index + 1, right.clipId)
        return project.copy(operations = reindex(moved, order), sequenceOrder = order)
    }

    fun canInsertAt(clip: EditOperation.MergeItem, offsetMs: Long): Boolean =
        offsetMs < MIN_SEGMENT_MS || clip.trimmedDurationMs - offsetMs < MIN_SEGMENT_MS ||
            canSplit(clip, offsetMs)

    /**
     * Inserts [added] at the playhead: before or after clips[index] when the playhead is
     * at an edge, otherwise between the two halves of a split.
     */
    fun insertAt(
        project: VideoProject,
        clips: List<EditOperation.MergeItem>,
        index: Int,
        offsetMs: Long,
        added: EditOperation.MergeItem
    ): VideoProject {
        val clip = clips.getOrNull(index) ?: return project
        if (!canInsertAt(clip, offsetMs)) return project

        var base = project
        var order = clips.map { it.clipId }
        var position = if (offsetMs < MIN_SEGMENT_MS) index else index + 1
        if (canSplit(clip, offsetMs)) {
            base = split(project, clips, index, offsetMs)
            order = base.sequenceOrder ?: return project
            position = index + 1
        }

        val ops = bindToClipIds(base.operations, clips).toMutableList()
        val before = order.getOrNull(position - 1)
        val after = order.getOrNull(position)
        // A transition across the insertion point now leads out of the new clip.
        for (i in ops.indices) {
            val op = ops[i]
            if (op is EditOperation.Transition && op.leftClipId == before && op.rightClipId == after) {
                ops[i] = op.copy(leftClipId = added.clipId)
            }
        }
        val mergeIndex = ops.indexOfFirst { it is EditOperation.Merge }
        if (mergeIndex >= 0) {
            val merge = ops[mergeIndex] as EditOperation.Merge
            ops[mergeIndex] = merge.copy(items = merge.items + added)
        } else {
            ops.add(EditOperation.Merge(listOf(added)))
        }
        val newOrder = order.toMutableList().apply { add(position, added.clipId) }
        return base.copy(operations = reindex(ops, newOrder), sequenceOrder = newOrder)
    }

    /** Ripple delete: later clips close the gap. */
    fun delete(
        project: VideoProject,
        clips: List<EditOperation.MergeItem>,
        index: Int
    ): VideoProject {
        val clip = clips.getOrNull(index) ?: return project
        if (clips.size <= 1) return project

        val ops = bindToClipIds(project.operations, clips).filterNot { op ->
            (op is EditOperation.MuteClip && op.clipId == clip.clipId) ||
                (op is EditOperation.ColorFilter && op.clipId == clip.clipId) ||
                (op is EditOperation.Adjust && op.clipId == clip.clipId) ||
                (op is EditOperation.Transition &&
                    (op.leftClipId == clip.clipId || op.rightClipId == clip.clipId))
        }.toMutableList()

        val order = clips.map { it.clipId }.filterNot { it == clip.clipId }
        val items = ops.filterIsInstance<EditOperation.Merge>().firstOrNull()?.items.orEmpty()
            .filterNot { it.clipId == clip.clipId }.toMutableList()
        var result = project

        if (clip.clipId == project.mainClipId) {
            // Promote the first surviving clip on the timeline to be the main clip.
            val promoted = items.first { it.clipId == order.first() }
            items.remove(promoted)
            ops.removeAll {
                it is EditOperation.Trim || it is EditOperation.SpeedMain ||
                    it is EditOperation.ReverseMain || it is EditOperation.MirrorMain ||
                    it is EditOperation.MaskMain
            }
            ops.add(0, EditOperation.Trim(promoted.trimStartMs, promoted.trimEndMs))
            if (promoted.speed != 1.0f) ops.add(EditOperation.SpeedMain(promoted.speed, promoted.proxyUri))
            if (promoted.isReversed) ops.add(EditOperation.ReverseMain(true, promoted.proxyUri))
            if (promoted.isMirrored) ops.add(EditOperation.MirrorMain(true))
            if (promoted.maskConfig.shape != EditOperation.MaskShape.NONE) {
                ops.add(EditOperation.MaskMain(promoted.maskConfig))
            }
            result = project.copy(
                sourceUri = promoted.uri,
                scrubProxyUri = promoted.scrubProxyUri,
                mainClipId = promoted.clipId
            )
        }

        val mergeIndex = ops.indexOfFirst { it is EditOperation.Merge }
        if (mergeIndex >= 0) {
            if (items.isEmpty()) ops.removeAt(mergeIndex)
            else ops[mergeIndex] = (ops[mergeIndex] as EditOperation.Merge).copy(items = items)
        }
        return result.copy(operations = reindex(ops, order), sequenceOrder = order)
    }

    /** Converts legacy index-only references to clip IDs before positions change. */
    private fun bindToClipIds(
        ops: List<EditOperation>,
        clips: List<EditOperation.MergeItem>
    ): List<EditOperation> = ops.map { op ->
        fun id(i: Int) = clips.getOrNull(i)?.clipId
        when (op) {
            is EditOperation.MuteClip -> if (op.clipId == null) op.copy(clipId = id(op.index)) else op
            is EditOperation.ColorFilter -> if (op.clipId == null) op.copy(clipId = id(op.index)) else op
            is EditOperation.Adjust -> if (op.clipId == null) op.copy(clipId = id(op.index)) else op
            is EditOperation.Transition ->
                if (op.leftClipId == null || op.rightClipId == null)
                    op.copy(leftClipId = id(op.index), rightClipId = id(op.index + 1))
                else op
            else -> op
        }
    }

    /** Export still reads `index` in places, so keep it in step with the new order. */
    private fun reindex(ops: List<EditOperation>, order: List<String>): List<EditOperation> =
        ops.map { op ->
            fun at(id: String?, old: Int) = order.indexOf(id).takeIf { it >= 0 } ?: old
            when (op) {
                is EditOperation.MuteClip -> op.copy(index = at(op.clipId, op.index))
                is EditOperation.ColorFilter -> op.copy(index = at(op.clipId, op.index))
                is EditOperation.Adjust -> op.copy(index = at(op.clipId, op.index))
                is EditOperation.Transition -> op.copy(index = at(op.leftClipId, op.index))
                else -> op
            }
        }
}
