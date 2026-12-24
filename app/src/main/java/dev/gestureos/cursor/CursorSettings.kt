package dev.gestureos.cursor

import android.content.Context
import androidx.core.content.edit

object CursorSettings {
    val balanced = CursorConfig(sensitivity = 1.65f, deadZone = 0.002f)
    val precision = balanced.copy(sensitivity = 1.2f, verticalSensitivity = 1.2f,
        minCutoff = 0.8f, beta = 10f, deadZone = 0.0025f, acceleration = 0.8f)
    val fast = balanced.copy(sensitivity = 2.2f, verticalSensitivity = 2.2f,
        minCutoff = 2.2f, beta = 20f, deadZone = 0.0015f, acceleration = 2.4f)

    private fun prefs(context: Context) = context.getSharedPreferences("cursor", Context.MODE_PRIVATE)

    fun load(context: Context): CursorConfig = runCatching {
        with(prefs(context)) {
            val gain = getFloat("sensitivity", balanced.sensitivity)
            balanced.copy(
                sensitivity = gain, verticalSensitivity = getFloat("vertical", gain),
                movement = Movement.valueOf(getString("movement", null) ?: Movement.ABSOLUTE.name),
                pointing = Pointing.valueOf(getString("pointing", null) ?: Pointing.RELAXED.name),
                acceleration = getFloat("acceleration", balanced.acceleration),
                minCutoff = getFloat("minCutoff", balanced.minCutoff),
                beta = getFloat("beta", balanced.beta),
                derivativeCutoff = getFloat("derivative", balanced.derivativeCutoff),
                graceMs = getLong("grace", balanced.graceMs),
                persistenceMs = getLong("persistence", balanced.persistenceMs),
                partialTracking = getBoolean("partial", false),
                deadZone = getFloat("deadZone", balanced.deadZone),
                region = CursorRect(getFloat("left", 0.15f), getFloat("top", 0.15f),
                    getFloat("right", 0.85f), getFloat("bottom", 0.85f)),
                pinchEntry = getFloat("entry", balanced.pinchEntry),
                pinchRelease = getFloat("release", balanced.pinchRelease),
                pointArmMs = getLong("arm", 200), pinchDebounceMs = getLong("debounce", 80),
                pinchConfirmMs = getLong("confirm", 200), releaseMs = getLong("releaseMs", 150),
                clickCooldownMs = getLong("cooldown", 450))
        }
    }.getOrDefault(balanced)

    fun save(context: Context, c: CursorConfig) = prefs(context).edit {
        putFloat("sensitivity", c.sensitivity)
        putFloat("vertical", c.verticalSensitivity)
        putString("movement", c.movement.name)
        putString("pointing", c.pointing.name)
        putFloat("acceleration", c.acceleration)
        putFloat("minCutoff", c.minCutoff)
        putFloat("beta", c.beta)
        putFloat("derivative", c.derivativeCutoff)
        putLong("grace", c.graceMs)
        putLong("persistence", c.persistenceMs)
        putBoolean("partial", c.partialTracking)
        putFloat("deadZone", c.deadZone)
        putFloat("left", c.region.left)
        putFloat("top", c.region.top)
        putFloat("right", c.region.right)
        putFloat("bottom", c.region.bottom)
        putFloat("entry", c.pinchEntry)
        putFloat("release", c.pinchRelease)
        putLong("arm", c.pointArmMs)
        putLong("debounce", c.pinchDebounceMs)
        putLong("confirm", c.pinchConfirmMs)
        putLong("releaseMs", c.releaseMs)
        putLong("cooldown", c.clickCooldownMs)
    }
}
