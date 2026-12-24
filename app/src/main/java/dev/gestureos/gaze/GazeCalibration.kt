package dev.gestureos.gaze

import dev.gestureos.cursor.CursorPoint
import dev.gestureos.face.EyeProfile
import dev.gestureos.face.FaceSample
import kotlin.math.hypot

class GazeCalibration(val extended: Boolean, val quick: Boolean, private val lids: EyeProfile?) {
    private val center = CursorPoint(.5f,.5f)
    val targets = buildList {
        if (!quick) {
            for (y in listOf(.1f,.5f,.9f)) for (x in listOf(.1f,.5f,.9f)) add(CursorPoint(x,y))
            if (extended) for (y in listOf(.3f,.7f)) for (x in listOf(.3f,.7f)) add(CursorPoint(x,y))
        }
        add(center)
    }
    private val accepted = mutableListOf<GazeFeatures>()
    private val window = mutableListOf<Pair<Long,GazeFeatures>>()
    private var previous = -1L
    private var settleUntil = -1L
    val index get() = accepted.size
    val done get() = index == targets.size
    val samples get() = window.size
    var quality = Quality.SETTLING
        private set
    enum class Quality { SETTLING, MISSING, UNSTEADY, SAMPLING }

    fun retry(previousTarget: Boolean = false) {
        if (previousTarget && accepted.isNotEmpty()) accepted.removeAt(accepted.lastIndex)
        settleUntil = -1
        window.clear()
        quality = Quality.SETTLING
    }

    fun add(sample: FaceSample, now: Long) {
        if (done) return
        val at = sample.at
        if (previous >= 0 && at-previous !in 1..220) retry()
        if (at <= previous) return
        previous = at
        if (settleUntil < 0) settleUntil = at+650
        val v = sample.face?.let { GazeFeatures.measure(it,lids) }
        if (v == null || sample.count != 1 || now-at !in 0..200) {
            window.clear()
            quality = Quality.MISSING
            return
        }
        if (at < settleUntil) return
        if (window.firstOrNull()?.second?.supports(v,.39f) == false) {
            window.clear()
            quality = Quality.UNSTEADY
            return
        }
        quality = Quality.SAMPLING
        window.add(at to v)
        if (samples < 10 || at-window.first().first < 900) return
        val mid = GazeFeatures.median(window.map { it.second })
        fun distance(p: GazeFeatures) = hypot(p.x-mid.x,p.y-mid.y)
        val mad = window.map { distance(it.second) }.median()
        val good = window.filter { distance(it.second) <= (mad*3).coerceIn(.006f,.032f) }
        if (mad > .018f || good.size < 9 || good.size < samples*.75f || good.last().first-good.first().first < 700) {
            quality = Quality.UNSTEADY
            window.removeAt(0)
            return
        }
        accepted.add(GazeFeatures.median(good.map { it.second }))
        retry()
    }

    fun result(aspect: Float, prior: GazeModel?, compensation: Float): GazeModel? {
        if (!done) return null
        if (quick) return prior?.recenter(accepted.single(),compensation)
        val rows = accepted.dropLast(1).mapIndexed { i,v -> Observation(targets[i],v) }
        return GazeFit.fit(rows,accepted.last(),aspect)
    }
}
