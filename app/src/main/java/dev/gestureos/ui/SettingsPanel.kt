package dev.gestureos.ui

import android.graphics.Color
import android.view.View
import android.widget.*
import androidx.activity.ComponentActivity
import dev.gestureos.R
import java.util.Locale

/** Small view helpers for the scrollable pages below the fixed live preview. */
class SettingsPanel(val activity: ComponentActivity, private val content: LinearLayout) {
    fun label(value: String, heading: Boolean = false) = TextView(activity).apply {
        text = value
        textSize = if (heading) 19f else 14f
        setTextColor(if (heading) Color.rgb(117,228,189) else Color.rgb(221,233,239))
        val padding = (6 * resources.displayMetrics.density).toInt()
        setPadding(0,padding,0,padding)
        content.addView(this)
    }
    fun label(res: Int) = label(activity.getString(res))
    fun button(text: String, action: () -> Unit) = Button(activity).apply {
        this.text = text
        isAllCaps = false
        setOnClickListener { action() }
        content.addView(this)
    }
    fun button(res: Int, action: () -> Unit) = button(activity.getString(res), action)
    fun toggle(label: Int, initial: Boolean, set: (Boolean) -> Unit = {}) = CheckBox(activity).apply {
        setText(label)
        isChecked = initial
        setOnCheckedChangeListener { _, value -> set(value) }
        content.addView(this)
    }

    fun slider(title: String, min: Float, max: Float, step: Float, initial: Float,
               default: Float, update: (Float) -> Unit): (Float) -> Unit {
        val label = label(title)
        val row = LinearLayout(activity)
        val bar = SeekBar(activity)
        bar.id = View.generateViewId()
        bar.contentDescription = title
        label.labelFor = bar.id
        bar.max = Math.round((max-min)/step)
        row.addView(bar, LinearLayout.LayoutParams(0,LinearLayout.LayoutParams.MATCH_PARENT,1f))
        content.addView(row)
        fun render(value: Float) {
            bar.progress = Math.round((value-min)/step)
            label.text = activity.getString(R.string.value_label,title,String.format(Locale.getDefault(),"%.2f",value))
        }
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(view: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val value = (min + step*progress).coerceIn(min,max)
                    render(value)
                    update(value)
                }
            }
            override fun onStartTrackingTouch(view: SeekBar) = Unit
            override fun onStopTrackingTouch(view: SeekBar) = Unit
        })
        row.addView(Button(activity).apply {
            setText(R.string.reset_one)
            isAllCaps = false
            setOnClickListener { render(default); update(default) }
        })
        render(initial)
        return ::render
    }
}
