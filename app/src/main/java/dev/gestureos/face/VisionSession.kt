package dev.gestureos.face

import android.content.Context
import androidx.core.content.edit
import dev.gestureos.interaction.InteractionModes

/** A fresh immutable plan is also a generation token. Only derived calibration and preferences persist. */
object VisionSession {
    @Volatile var plan = VisionPlan()
        private set
    private fun prefs(context: Context) = context.getSharedPreferences("eyes",Context.MODE_PRIVATE)
    fun profile(context: Context) = EyeProfile.decode(prefs(context).getString("profile", null))
    fun calibrate(context: Context, value: EyeProfile?) {
        prefs(context).edit { putString("profile",value?.encode()) }
        select(context,InputMode.HAND)
    }
    fun shortcuts(context: Context): Shortcuts = with(prefs(context)) {
        Shortcuts(getBoolean("double",false),getBoolean("long",false),getBoolean("back",false),
            getBoolean("home",false),getBoolean("pause",false),getBoolean("resume",false),
            getLong("minimum",0),getLong("hold",800),getLong("interval",550),getLong("cooldown",400))
    }
    fun save(context: Context, s: Shortcuts) {
        prefs(context).edit {
            putBoolean("double",s.doubleTap)
            putBoolean("long",s.longPress)
            putBoolean("back",s.back)
            putBoolean("home",s.home)
            putBoolean("pause",s.pause)
            putBoolean("resume",s.resume)
            putLong("minimum",s.minimumMs)
            putLong("hold",s.holdMs)
            putLong("interval",s.doubleMs)
            putLong("cooldown",s.cooldownMs)
        }
        select(context,plan.mode)
    }
    fun select(context: Context, mode: InputMode): Boolean {
        val eyes = profile(context)
        if (mode.usesWink && eyes == null) return false
        InteractionModes.clear()
        plan = VisionPlan(mode,eyes,shortcuts(context))
        return true
    }
}
