package dev.gestureos.gaze

import android.content.Context
import android.hardware.display.DisplayManager
import android.view.Display
import androidx.core.content.edit
import dev.gestureos.face.InputMode
import dev.gestureos.face.VisionSession

class GazeStore(private val context: Context) {
    private val prefs = context.getSharedPreferences("gaze_v1",Context.MODE_PRIVATE)
    val rotation get() = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).rotation
    var method: EyeMethod
        get() = if (prefs.getBoolean("relative",false)) EyeMethod.RELATIVE else EyeMethod.DIRECT
        set(value) = prefs.edit { putBoolean("relative",value == EyeMethod.RELATIVE) }
    var settings: GazeSettings
        get() = GazeSettings.decode(prefs.getString(method.name,null))
        set(value) = prefs.edit { putString(method.name,value.encode()) }
    fun model() = GazeModel.decode(prefs.getString("fit_$rotation",null))
    fun save(model: GazeModel?) = prefs.edit { putString("fit_$rotation",model?.encode()) }
    fun provider(): GazeCursorProvider? {
        val plan = VisionSession.plan
        if (plan.mode != InputMode.EYE_CONTROL) return null
        return model()?.let { GazeCursorProvider(it,method,settings,plan) }
    }
    companion object {
        fun color(s: GazeSettings) = when(s.color) {
            1 -> 0xffffc649.toInt()
            2 -> 0xfff788da.toInt()
            else -> 0xff59d2ff.toInt()
        }
    }
}
