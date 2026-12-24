package dev.gestureos.cursor

import android.content.Context
import androidx.core.content.edit

object CursorSettings {
    val balanced = CursorConfig(sensitivity = 1.65f, deadZone = 0.002f)
    val precision = balanced.copy(sensitivity = 1.2f, verticalSensitivity = 1.2f,
        minCutoff = 0.8f, beta = 10f, deadZone = 0.0025f, acceleration = 0.8f)
    val fast = balanced.copy(sensitivity = 2.2f, verticalSensitivity = 2.2f,
        minCutoff = 2.2f, beta = 20f, deadZone = 0.0015f, acceleration = 2.4f)

    val fastPrecise = balanced.copy(sensitivity = 2f, verticalSensitivity = 1.85f,
        minCutoff = 0.85f, beta = 22f, derivativeCutoff = 2.2f, precisionGain = 0.55f,
        deadZone = 0.0018f, acceleration = 2.7f, edgeInset = 0.025f)

    fun orientation(context: Context) =
        if (context.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE)
            "landscape" else "portrait"

    private fun prefs(context: Context) = context.getSharedPreferences("cursor", Context.MODE_PRIVATE)

    fun load(context: Context): CursorConfig = saved(context, "active") ?: legacy(context)

    fun saved(context: Context, slot: String) =
        prefs(context).getString(orientation(context) + "." + slot, null)?.let(ProfileCodec::decode)

    private fun legacy(context: Context): CursorConfig = runCatching {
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

    fun save(context: Context, c: CursorConfig, slot: String = "active") = prefs(context).edit {
        putString(orientation(context) + "." + slot, ProfileCodec.encode(c))
    }
}
