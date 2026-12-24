package dev.gestureos.gaze

import dev.gestureos.cursor.CursorPoint
import dev.gestureos.interaction.SystemAction
import kotlin.math.*
import kotlin.random.Random

data class TestTarget(val point: CursorPoint, val large: Boolean)
data class Trial(val target: TestTarget, val predicted: CursorPoint, val dx: Float, val dy: Float,
                 val error: Float, val jitter: Float, val acquiredMs: Long?, val hit: Boolean)

/** Local selections only. An off-target tap or a duplicate is counted separately from a miss. */
class GazeAccuracy(private val width: Float, private val height: Float, random: Random = Random.Default) {
    val targets = (0..8).shuffled(random).mapIndexed { index,i ->
        fun axis(region: Int): Float = when(region) {
            0 -> .045f + .04f*random.nextFloat()
            1 -> .395f + .21f*random.nextFloat()
            else -> .915f + .04f*random.nextFloat()
        }
        TestTarget(CursorPoint(axis(i%3),axis(i/3)),index%2 == 0)
    }
    val trials = mutableListOf<Trial>()
    var falseSelections = 0
        private set
    val done get() = trials.size == targets.size
    val target get() = targets[trials.size]
    val radius get() = min(width,height)*if (target.large) .042f else .019f
    private val points = mutableListOf<CursorPoint>()
    val samples get() = points.size
    private var start = -1L
    private var acquired: Long? = null
    private var entered = -1L
    private var hit = false

    private fun distance(p: CursorPoint, q: CursorPoint) = hypot((p.x-q.x)*width,(p.y-q.y)*height)
    fun add(output: GazeOutput, t: Long) {
        if (done) return
        if (start < 0) start = t
        val elapsed = t-start
        val p = output.cursor.position
        val inside = p != null && distance(p,target.point) <= radius
        if (output.decision.action == SystemAction.TAP) {
            if (inside && !hit && elapsed >= 600) hit = true else falseSelections++
        }
        if (p == null || output.status !in listOf(GazeStatus.STEADY,GazeStatus.MOVING)) {
            entered = -1
            return
        }
        if (inside) {
            if (entered < 0) entered = t
            if (t-entered >= 120 && acquired == null) acquired = t-start
        } else entered = -1
        if (elapsed >= 800) points.add(p)
        if (elapsed < 3600 || points.size < 10) return
        val prediction = CursorPoint(points.map { it.x }.median(),points.map { it.y }.median())
        val q = target.point
        trials.add(Trial(target,prediction,(prediction.x-q.x)*width,(prediction.y-q.y)*height,
            distance(prediction,q),points.map { distance(it,prediction) }.median(),acquired,hit))
        start = -1
        acquired = null
        hit = false
        entered = -1
        points.clear()
    }
    val median get() = trials.map { it.error }.median()
    val p95 get() = trials.map { it.error }.sorted()[ceil(.95*trials.size).toInt()-1]
    val jitter get() = trials.map { it.jitter }.median()
    val horizontal get() = trials.map { abs(it.dx) }.median()
    val vertical get() = trials.map { abs(it.dy) }.median()
    val acquisition get() = trials.mapNotNull { it.acquiredMs?.toFloat() }.takeIf { it.isNotEmpty() }?.median()
}
