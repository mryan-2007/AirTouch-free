package dev.gestureos.gaze

import dev.gestureos.face.EyeProfile
import dev.gestureos.face.Face
import kotlin.math.abs

/** Both eye axes already run image-left to image-right, in eye widths, prior to preview mirroring. */
data class GazeFeatures(
    val x: Float, val y: Float, val disparityX: Float, val disparityY: Float,
    val yaw: Float, val pitch: Float, val roll: Float, val cx: Float, val cy: Float,
    val scale: Float, val separation: Float,
) {
    fun values() = listOf(x,y,disparityX,disparityY,yaw,pitch,roll,cx,cy,scale,separation)
    fun supports(other: GazeFeatures, multiplier: Float = 1f): Boolean =
        abs(yaw-other.yaw) <= 9*multiplier && abs(pitch-other.pitch) <= 9*multiplier &&
        abs(roll-other.roll) <= 12*multiplier && abs(cx-other.cx) <= scale*.28f*multiplier &&
        abs(cy-other.cy) <= scale*.28f*multiplier && abs(other.scale/scale-1) <= .20f*multiplier &&
        abs(other.separation/separation-1) <= .21f*multiplier

    companion object {
        const val SIZE = 11
        fun from(v: List<Float>) = GazeFeatures(v[0],v[1],v[2],v[3],v[4],v[5],v[6],v[7],v[8],v[9],v[10])
        fun median(rows: List<GazeFeatures>): GazeFeatures {
            val vectors = rows.map { it.values() }
            return from(List(SIZE) { i -> vectors.map { it[i] }.median() })
        }

        fun pose(f: Face): GazeFeatures {
            val r = f.right
            val l = f.left
            return GazeFeatures((r.horizontal+l.horizontal)/2,(r.vertical+l.vertical)/2,
                r.horizontal-l.horizontal,r.vertical-l.vertical,f.yaw,f.pitch,f.roll,
                f.center.x,f.center.y,f.width,f.interocular)
        }
        fun open(f: Face, lids: EyeProfile?): Boolean = if (lids != null)
            lids.right.open(f.right) && lids.left.open(f.left)
        else minOf(f.right.ear,f.left.ear) >= .105f && maxOf(f.right.blink,f.left.blink) < .36f

        fun measure(f: Face, lids: EyeProfile?): GazeFeatures? {
            if (!f.safe || !open(f,lids) || !f.right.irisValid || !f.left.irisValid) return null
            val v = pose(f)
            return v.takeIf { it.values().all(Float::isFinite) && it.scale > .06f &&
                it.separation/it.scale in .40f.. .92f && abs(it.disparityX) < .19f &&
                abs(it.disparityY) < .115f && abs(it.x) < .34f && abs(it.y) < .24f }
        }
    }
}

internal fun List<Float>.median(): Float {
    val sorted = sorted()
    return (sorted[(size-1)/2]+sorted[size/2])*.5f
}
