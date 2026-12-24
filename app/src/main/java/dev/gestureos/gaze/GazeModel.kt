package dev.gestureos.gaze

import dev.gestureos.cursor.CursorPoint
import kotlin.math.*

data class Observation(val target: CursorPoint, val features: GazeFeatures)

private fun GazeFeatures.vector(head: Boolean) = if (head)
    listOf(x,y,yaw,pitch,cx,cy,scale) else listOf(x,y)

data class Regression(val means: List<Float>, val scales: List<Float>,
                      val horizontal: List<Float>, val vertical: List<Float>) {
    val usesHead get() = means.size > 2
    init {
        require(means.size in listOf(2,7) && scales.size == means.size && scales.all { it > 0 })
        require(horizontal.size == means.size+1 && vertical.size == horizontal.size)
        require((means+scales+horizontal+vertical).all { it.isFinite() && abs(it) < 1000 })
    }

    fun predict(v: GazeFeatures, compensation: Float, reference: GazeFeatures): CursorPoint {
        val values = v.vector(usesHead)
        val base = reference.vector(usesHead)
        fun axis(weights: List<Float>): Float {
            var sum = weights.last()
            for (i in means.indices) {
                val input = if (i < 2) values[i] else base[i]+compensation*(values[i]-base[i])
                sum += weights[i] * ((input-means[i])/scales[i]).coerceIn(-3f,3f)
            }
            return sum
        }
        return CursorPoint(axis(horizontal),axis(vertical))
    }
}

data class GazeModel(val reference: GazeFeatures, val fit: Regression, val error: Float,
                     val aspect: Float, val correction: CursorPoint = CursorPoint(0f,0f)) {
    init {
        require(reference.values().all { it.isFinite() } && reference.scale > 0 && reference.separation > 0)
        require(aspect in .2f..5f && error in 0f.. .25f && correction.finite() &&
            abs(correction.x) <= .22f && abs(correction.y) <= .22f)
    }

    fun predict(v: GazeFeatures, compensation: Float = 1f): CursorPoint? {
        if (!reference.supports(v) || abs(v.disparityX-reference.disparityX) > .08f ||
            abs(v.disparityY-reference.disparityY) > .065f) return null
        val raw = fit.predict(v, compensation, reference)
        val p = CursorPoint(raw.x+correction.x,raw.y+correction.y)
        return p.takeIf { it.x in -.28f..1.28f && it.y in -.28f..1.28f }
    }

    fun recenter(v: GazeFeatures, compensation: Float): GazeModel? {
        val p = predict(v,compensation) ?: return null
        val delta = CursorPoint(correction.x+.5f-p.x,correction.y+.5f-p.y)
        return runCatching { copy(correction = delta) }.getOrNull()
    }

    fun encode() = (reference.values()+listOf(error,aspect,correction.x,correction.y)+
        fit.means+fit.scales+fit.horizontal+fit.vertical).joinToString("|")

    companion object {
        fun decode(data: String?): GazeModel? = runCatching {
            val v = checkNotNull(data).split('|').map(String::toFloat)
            val i = GazeFeatures.SIZE
            val n = (v.size-i-6)/4
            require(v.size == i+6+4*n)
            var index = i+4
            fun read(size: Int) = v.subList(index,index+size).also { index += size }
            GazeModel(GazeFeatures.from(v), Regression(read(n),read(n),read(n+1),read(n+1)),
                v[i],v[i+1],CursorPoint(v[i+2],v[i+3]))
        }.getOrNull()
    }
}

/** Each fixation contributes exactly one row, including during leave-one-target-out validation. */
object GazeFit {
    private fun train(rows: List<Observation>, head: Boolean, penalty: Double): Regression {
        val inputs = rows.map { it.features.vector(head) }
        val n = inputs.first().size
        val means = List(n) { i -> inputs.map { it[i] }.average().toFloat() }
        // Floors keep tiny head tremor or measurement noise from acquiring large coefficients.
        val floor = listOf(.003f,.003f,2f,2f,.012f,.012f,.015f)
        val scales = List(n) { i ->
            max(floor[i],sqrt(inputs.map { (it[i]-means[i]).toDouble().pow(2) }.average()).toFloat())
        }
        val design = inputs.map { row -> DoubleArray(n) { i -> (row[i]-means[i]).toDouble()/scales[i] } }
        // Cholesky of the positive definite ridge system. The intercept is unpenalized.
        val l = Array(n) { DoubleArray(n) }
        for (i in 0 until n) for (j in 0..i) {
            var s = design.sumOf { it[i]*it[j] }
            if (i == j) s += if (i < 2) penalty else 5.0
            for (k in 0 until j) s -= l[i][k]*l[j][k]
            l[i][j] = if (i == j) sqrt(s) else s/l[j][j]
        }
        fun solve(values: List<Float>): List<Float> {
            val intercept = values.average()
            val a = DoubleArray(n)
            for (i in 0 until n) {
                var s = rows.indices.sumOf { design[it][i]*(values[it]-intercept) }
                for (k in 0 until i) s -= l[i][k]*a[k]
                a[i] = s/l[i][i]
            }
            for (i in n-1 downTo 0) {
                for (k in i+1 until n) a[i] -= l[k][i]*a[k]
                a[i] /= l[i][i]
            }
            return a.map(Double::toFloat)+intercept.toFloat()
        }
        return Regression(means,scales,solve(rows.map { it.target.x }),solve(rows.map { it.target.y }))
    }

    fun fit(rows: List<Observation>, endCenter: GazeFeatures, aspect: Float): GazeModel? {
        if (rows.size < 9 || rows.distinctBy { it.target }.size != rows.size || aspect !in .2f..5f ||
            rows.any { !it.target.finite() || it.target != it.target.clamped() ||
                it.features.values().any { x -> !x.isFinite() } }) return null
        val center = rows.singleOrNull { it.target == CursorPoint(.5f,.5f) }?.features ?: return null
        val ref = GazeFeatures.median(rows.map { it.features })
        if (!ref.supports(endCenter) || rows.any { !ref.supports(it.features) }) return null
        val baseline = train(rows,false,.1)
        val x = baseline.horizontal
        val y = baseline.vertical
        if (abs(x[0]*y[1]-x[1]*y[0]) < .018f) return null
        fun error(a: CursorPoint, b: CursorPoint) = hypot((a.x-b.x)*aspect,a.y-b.y)/hypot(aspect,1f)
        var best = Float.POSITIVE_INFINITY
        var model = baseline
        for (head in listOf(false,true)) for (penalty in listOf(.05,.5,1.5)) {
            val errors = rows.indices.map { i ->
                val fold = train(rows.filterIndexed { j,_ -> i != j },head,penalty)
                error(fold.predict(rows[i].features,1f,ref),rows[i].target)
            }
            val rms = sqrt(errors.map { it*it }.average()).toFloat()
            // Require a material held-out improvement before learning any head correction.
            if (rms < best * (if (head && !model.usesHead) .85f else 1f)) {
                best = rms
                model = train(rows,head,penalty)
            }
        }
        if (best > .25f || error(model.predict(center,1f,ref),model.predict(endCenter,1f,ref)) > .105f) return null
        val result = GazeModel(ref,model,best,aspect)
        if (rows.any { result.predict(it.features) == null }) return null
        return result.recenter(GazeFeatures.median(listOf(center,endCenter)),1f)
    }
}
