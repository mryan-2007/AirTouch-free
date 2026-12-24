package dev.gestureos.camera

import dev.gestureos.cursor.CursorPoint
import dev.gestureos.cursor.CursorTransform

/**
 * The analyzer packs an upright crop, with (0,0) at its own top left. Its ImageInfo rotation
 * is now zero. CoordinateTransform still expects sensor-oriented viewport fractions, scaled
 * to that crop's dimensions. Undo the physical rotation in unit space before that mapping.
 * CameraX then owns the preview rotation, FIT/FILL, translation and lens mirror.
 */
fun CursorTransform.fromUprightCrop(width: Int, height: Int, sensorRotation: Int): CursorTransform {
    require(width > 0 && height > 0)
    fun project(x: Float, y: Float): CursorPoint {
        val uv = when (sensorRotation) {
            0 -> CursorPoint(x, y)
            90 -> CursorPoint(y, 1 - x)
            180 -> CursorPoint(1 - x, 1 - y)
            270 -> CursorPoint(1 - y, x)
            else -> error("Invalid camera rotation")
        }
        return map(CursorPoint(uv.x * width, uv.y * height))
    }
    val o = project(0f, 0f)
    val x = project(1f, 0f)
    val y = project(0f, 1f)
    return CursorTransform((x.x-o.x)/width, (y.x-o.x)/height, o.x,
        (x.y-o.y)/width, (y.y-o.y)/height, o.y)
}
