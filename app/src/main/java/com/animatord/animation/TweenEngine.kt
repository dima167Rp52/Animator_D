package com.animatord.animation

import com.animatord.data.DrawObject
import com.animatord.data.NormalizedPoint

fun interpolateObjects(
    from: List<DrawObject>,
    to: List<DrawObject>,
    progress: Float
): List<DrawObject> {
    val t = progress.coerceIn(0f, 1f)
    val oldById = from.associateBy { it.id }
    val newIds = to.map { it.id }.toSet()

    val blended = to.mapNotNull { target ->
        val source = oldById[target.id] ?: return@mapNotNull if (t >= 0.5f) target else null
        val pointCount = minOf(source.points.size, target.points.size)
        val points = if (pointCount > 0 && source.points.size == target.points.size) {
            source.points.indices.map { index ->
                NormalizedPoint(
                    lerp(source.points[index].x, target.points[index].x, t),
                    lerp(source.points[index].y, target.points[index].y, t)
                )
            }
        } else target.points
        target.copy(
            left = lerp(source.left, target.left, t),
            top = lerp(source.top, target.top, t),
            right = lerp(source.right, target.right, t),
            bottom = lerp(source.bottom, target.bottom, t),
            points = points
        )
    }

    val disappearing = from.filter { it.id !in newIds && t < 0.5f }
    return disappearing + blended
}

private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t
