package dev.gestureos.face


data class LidRange(val open: Float, val shut: Float, val floor: Float, val peak: Float) {
    init {
        require(open in 0.09f..0.65f && shut in 0f..open * 0.75f)
        require(floor in 0f..0.5f && peak in (floor + 0.25f)..1f)
    }
    private fun geometry(e: Eye) = ((open - e.ear) / (open - shut)).coerceIn(0f, 1f)
    private fun expression(e: Eye) = ((e.blink - floor) / (peak - floor)).coerceIn(0f, 1f)
    fun evidence(e: Eye) = minOf(geometry(e), expression(e))
    fun open(e: Eye) = geometry(e) < 0.37f && expression(e) < 0.37f
}

data class EyeProfile(val right: LidRange, val left: LidRange, val minimumMs: Long, val brow: Float) {
    init { require(minimumMs in 180..300 && brow in 0f..1f) }
    fun encode() = listOf(right.open,right.shut,right.floor,right.peak,left.open,left.shut,left.floor,left.peak,
        minimumMs,brow).joinToString("|")
    companion object {
        fun decode(data: String?): EyeProfile? = runCatching {
            val v = checkNotNull(data).split('|')
            require(v.size == 10)
            fun lid(i: Int) = LidRange(v[i].toFloat(),v[i+1].toFloat(),v[i+2].toFloat(),v[i+3].toFloat())
            EyeProfile(lid(0),lid(4),v[8].toLong(),v[9].toFloat())
        }.getOrNull()
    }
}

enum class EyeStep { OPEN, BLINK, RIGHT, LEFT, HOLD_RIGHT, HOLD_LEFT, LOOK, CONFIRM_RIGHT, DONE }

/** Record independent events only after reopening. Keep derived metrics, never frames or outlines. */
class EyeCalibration {
    var step = EyeStep.OPEN
        private set
    var count = 0
        private set
    val required get() = when(step) {
        EyeStep.OPEN, EyeStep.LOOK -> 24
        EyeStep.BLINK -> 3
        EyeStep.RIGHT, EyeStep.LEFT -> 5
        else -> 1
    }
    private val open = mutableListOf<FloatArray>()
    private val right = mutableListOf<Pair<Float,Float>>()
    private val left = mutableListOf<Pair<Float,Float>>()
    private val durations = mutableListOf<Long>()
    private val blinks = mutableListOf<Long>()
    private var start = -1L
    private var previous = -1L
    private var previousFace: Face? = null
    private var armed = false
    private var minimum = 1f
    private var peak = 0f
    private var low = 1f
    private var high = -1f
    private var maxOpenBlink = 0f
    private var minOpenRatio = 1f
    private fun median(values: List<Float>) = values.sorted()[values.size / 2]
    private fun base(i: Int) = median(open.map { it[i] })
    private fun cancel() {
        start = -1
        armed = false
        minimum = 1f
        peak = 0f
    }
    private fun advance() {
        count++
        if (count >= required) {
            step = EyeStep.entries[step.ordinal+1]
            count = 0
            cancel()
        }
    }
    fun interrupt() {
        cancel()
        previousFace = null
        if (step == EyeStep.OPEN) { count = 0; open.clear() }
    }
    fun add(sample: FaceSample) {
        if (step == EyeStep.DONE) return
        val f = sample.face
        val t = sample.at
        val gap = previous >= 0 && t - previous !in 1..200
        previous = t
        if (gap || f == null || sample.count != 1 || !f.safe || previousFace?.let { !f.continuous(it) } == true) {
            interrupt()
            return
        }
        previousFace = f
        val r = f.right
        val l = f.left
        if (step == EyeStep.OPEN) {
            if (minOf(r.ear,l.ear) < 0.10f || maxOf(l.blink,r.blink) > 0.42f) return
            open.add(floatArrayOf(r.ear,l.ear,r.blink,l.blink,f.brow))
            advance()
            return
        }
        val ro = r.ear >= base(0)*0.74f && r.blink <= base(2)+0.25f
        val lo = l.ear >= base(1)*0.74f && l.blink <= base(3)+0.25f
        if (step == EyeStep.LOOK) {
            if (ro && lo) {
                val x = (r.horizontal + l.horizontal)/2
                low = minOf(x,low)
                high = maxOf(x,high)
                minOpenRatio = minOf(minOpenRatio,r.ear/base(0),l.ear/base(1))
                maxOpenBlink = maxOf(maxOpenBlink,r.blink,l.blink)
                if (count < required-1 || high-low > 0.055f) advance()
            }
            return
        }
        val both = step == EyeStep.BLINK
        val isRight = step != EyeStep.LEFT && step != EyeStep.HOLD_LEFT
        val hold = step == EyeStep.HOLD_RIGHT || step == EyeStep.HOLD_LEFT
        val eye = if (isRight) r else l
        val rc = r.ear <= base(0)*0.7f && r.blink >= base(2)+0.27f
        val lc = l.ear <= base(1)*0.7f && l.blink >= base(3)+0.27f
        if (ro && lo) {
            if (start >= 0) {
                val duration = t - start
                if (both && duration in 30..500) { blinks.add(duration); advance() }
                else if (!both && (if (hold) duration in 700..3500 else duration in 170..690)) {
                    if (step != EyeStep.CONFIRM_RIGHT) {
                        (if (isRight) right else left).add(minimum to peak)
                        if (!hold) durations.add(duration)
                    }
                    advance()
                }
            }
            cancel()
            armed = true
        } else if (!both && !(if (isRight) lo else ro)) {
            cancel()
        } else if (armed && (if (both) rc && lc else if (isRight) rc else lc)) {
            if (start < 0) start = t
            minimum = minOf(minimum,eye.ear)
            peak = maxOf(peak,eye.blink)
        } else if (start >= 0 && t - start > 3500) cancel()
    }

    fun profile(): EyeProfile? {
        if (step != EyeStep.DONE) return null
        fun range(i: Int, events: List<Pair<Float,Float>>) = LidRange(
            base(i) * (0.85f + 0.15f * minOpenRatio), median(events.map { it.first }),
            base(i+2)*0.85f + 0.15f*maxOpenBlink, median(events.map { it.second }))
        val ms = maxOf(blinks.sorted()[1] + 40, durations.sorted()[4]*3/5).coerceIn(180L,250L)
        return runCatching { EyeProfile(range(0,right),range(1,left),ms,base(4)) }.getOrNull()
    }
}
