package org.thaibridge.app

internal data class SegmentOrigin(val sessionId: String, val sequence: Long, val firstFrame: Long)

internal data class MergePlan(
    val model: Model, val interrupted: Boolean, val captured: Long?, val segments: List<TranscriptSegment>
)

/** A new transcript, in selection order, with intact recognition layers and original provenance. */
internal fun planMerge(sources: List<Pair<Meeting, List<TranscriptSegment>>>, continuous: Boolean): MergePlan {
    val result = mutableListOf<TranscriptSegment>()
    var offset = 0L
    for ((source, segments) in sources) {
        require(source.state in setOf("finished", "interrupted") && source.saved && segments.isNotEmpty()) {
            "Select saved sessions with finalized transcript sections."
        }
        for (segment in segments) {
            result.add(segment.copy(
                sequence = result.size + 1L,
                firstFrame = if (continuous) Math.addExact(offset, segment.firstFrame) else segment.firstFrame,
                origin = segment.origin ?: SegmentOrigin(source.id, segment.sequence, segment.firstFrame)
            ))
        }
        val span = maxOf(source.captured ?: 0L, source.finalized,
            segments.maxOf { Math.addExact(it.firstFrame, it.frames) })
        offset = Math.addExact(offset, span)
    }
    val models = result.map { checkNotNull(it.model) }.distinct()
    val summary = models.singleOrNull() ?: Model("mixed", "multiple", "multiple", "multiple")
    return MergePlan(summary, sources.any { it.first.state == "interrupted" },
        offset.takeIf { sources.all { it.first.captured != null } }, result)
}
