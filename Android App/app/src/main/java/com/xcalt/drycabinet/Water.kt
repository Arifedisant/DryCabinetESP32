package com.xcalt.drycabinet

import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.dp
import kotlin.math.*
import kotlin.random.Random

// Water on and behind the reading, the same scene as on the web page.
// Units: the ring has its centre at 150, 150 and a radius of 131.

// Everything that follows the humidity: pairs of humidity and value.
private val WET = floatArrayOf(30f, .04f, 36f, .10f, 41f, .22f, 45f, .40f, 50f, .55f, 60f, .78f, 70f, .95f, 80f, 1f)      // wet part of the characters
private val RATE = floatArrayOf(30f, .15f, 36f, .22f, 41f, .40f, 45f, 1.1f, 50f, 2.4f, 60f, 6f, 70f, 10f, 80f, 14f)       // drops per second
private val SPIN = floatArrayOf(30f, .20f, 36f, .30f, 41f, .45f, 45f, .85f, 50f, 1.2f, 60f, 2f, 70f, 2.7f, 80f, 3f)       // fan turns per second

private fun by(t: FloatArray, v: Float): Float {
    if (v <= t[0]) return t[1]
    for (i in 2 until t.size step 2) if (v <= t[i]) return t[i - 1] + (t[i + 1] - t[i - 1]) * (v - t[i - 2]) / (t[i] - t[i - 2])
    return t.last()
}

/** Weight in dry air and in humid air, smallest and largest radius. */
private enum class Kind(val dry: Float, val humid: Float, val from: Float, val to: Float) {
    Tear(4f, 3f, 2.8f, 3.7f), Bead(5f, 2f, 1.7f, 2.5f), Long(1f, 3f, 2f, 2.7f), Fat(.3f, 3f, 4.4f, 5.6f),
    Twin(1f, 2.5f, 2.7f, 3.4f), Bean(1.5f, 2f, 2.7f, 3.5f), Spray(.6f, 2.5f, .8f, 1.3f),
}

private class Glyph(val c: Char, val x: Float, val w: Float, val base: Float, val cap: Float) {
    val tip = x + w * when (c) { '1' -> .55f; '2' -> .3f; '4' -> .7f; '7' -> .35f; '%' -> .78f; else -> .5f }
    val big = when (c) { '.' -> .7f; '%' -> .75f; else -> 1f }
}
private class Hang(var wait: Float) { var kind: Kind? = null; var r = 0f; var dx = 0f; var age = 0f; var dur = 1f }
private class Drop(val kind: Kind, val r: Float, var x: Float, var y: Float, var v: Float, val vx: Float, var age: Float, val turn: Float)
private class Bit(var x: Float, var y: Float, val vx: Float, var v: Float, val r: Float)
private class Ring(val x: Float, val r: Float) { var age = 0f }
private class Air(var x: Float, var y: Float, val r: Float, val at: Float, val v: Float)
private class Slide(val glyph: Int, val c: Char, val x: Float, val a: Float, val b: Float, val r: Float, var v: Float) { var y = a + 1; var stop = 0f }

private const val N = 81
private const val X0 = 30f
private const val DX = 3f
private const val G = 330f
/** Upright strokes a bead can slide down: place in the width, then the start and the end in the height. */
private val RUNS = mapOf(
    '0' to listOf(floatArrayOf(.17f, .22f, .8f), floatArrayOf(.83f, .22f, .8f)), '1' to listOf(floatArrayOf(.56f, .05f, 1f)), '4' to listOf(floatArrayOf(.7f, .05f, 1f)),
    '5' to listOf(floatArrayOf(.22f, .02f, .48f)), '6' to listOf(floatArrayOf(.17f, .3f, .8f)), '9' to listOf(floatArrayOf(.83f, .2f, .7f)),
)
private fun rnd(a: Float, b: Float) = a + Random.nextFloat() * (b - a)
private fun hash(n: Int): Float { val s = sin(n * 127.1) * 43758.5453; return (s - floor(s)).toFloat() }

class Sea {
    internal var own: LayoutCoordinates? = null
    internal val at = arrayOfNulls<LayoutCoordinates>(2)      // the number and the percent sign
    internal val text = arrayOfNulls<TextLayoutResult>(2)
    internal val frame = mutableLongStateOf(0L)
    internal val z = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { typeface = android.graphics.Typeface.DEFAULT_BOLD }
    private var last = 0L
    internal var sec = 0f; internal var rh = 0f; internal var work = -1f
    private var glyphs = emptyList<Glyph>()
    private val emit = ArrayList<Hang>(); private val drops = ArrayList<Drop>(); private val bits = ArrayList<Bit>()
    private val rings = ArrayList<Ring>(); private val air = ArrayList<Air>(); private val slides = ArrayList<Slide>()
    private val high = FloatArray(N); private val speed = FloatArray(N)
    private val path = Path()
    private val body = Brush.radialGradient(0f to Color(0xFFD5ECFF), .35f to Color(0xFF78BBFF), 1f to Color(0xFF1F6FC9), center = Offset(-.35f, -.4f), radius = 1.75f)
    private val deep = Brush.verticalGradient(listOf(Blue, Color(0xFF123F78)), 205f, 268f)

    private fun top() = 236 - 34 * ((rh - 30) / 30).coerceIn(0f, 1f)
    private fun level(x: Float): Float { val p = ((x - X0) / DX).coerceIn(0f, N - 1.001f); val i = p.toInt(); return top() - (high[i] + (high[i + 1] - high[i]) * (p - i)) }

    /** The characters of the reading in the units of the drawing. */
    internal fun measure(zero: Offset, u: Float, density: Float, fontScale: Float) {
        val own = own?.takeIf { it.isAttached }
        glyphs = if (own == null) emptyList() else (0..1).flatMap { n ->
            val at = at[n]?.takeIf { it.isAttached }; val t = text[n]
            if (at == null || t == null) return@flatMap emptyList()
            val from = own.localPositionOf(at, Offset.Zero) - zero; val chars = t.layoutInput.text
            val cap = t.layoutInput.style.fontSize.value * density * fontScale * .715f / u
            chars.indices.filter { chars[it] != ' ' && it < t.layoutInput.text.length }.map { i ->
                val b = t.getBoundingBox(i)
                Glyph(chars[i], (from.x + b.left) / u, b.width / u, (from.y + t.firstBaseline) / u, if (chars[i] == '.') cap * .16f else cap)
            }
        }
        while (emit.size < glyphs.size) emit.add(Hang(rnd(0f, 1.5f)))
        while (emit.size > glyphs.size) emit.removeAt(emit.size - 1)
    }

    internal fun advance(now: Long, still: Boolean, drying: Boolean, reading: Float) {
        val dt = if (still) 0f else ((now - last) / 1e9f).coerceIn(0f, .05f)
        last = now; sec = (sec + dt) % 3600f
        val want = if (drying) 1f else 0f
        if (work < 0) { work = want; rh = reading }
        val ease = if (still) 1f else 1 - exp(-2 * dt)
        work += (want - work) * ease; rh += (reading - rh) * ease
        val n = ceil(dt * 120).toInt()
        repeat(n) { step(dt / n) }
    }

    private fun pick(): Kind {
        val q = ((rh - 40) / 30).coerceIn(0f, 1f); val all = Kind.entries
        var r = Random.nextFloat() * all.sumOf { (it.dry + (it.humid - it.dry) * q).toDouble() }.toFloat()
        for (k in all) { r -= k.dry + (k.humid - k.dry) * q; if (r <= 0) return k }
        return Kind.Tear
    }
    private fun hit(x: Float, power: Float, wide: Float) {
        val c = (x - X0) / DX
        for (i in max(1, floor(c - 4).toInt())..min(N - 2, (c + 4).toInt())) speed[i] -= power * exp(-(i - c) * (i - c) / wide)
    }
    private fun release(o: Glyph, e: Hang, kind: Kind) {
        val x = o.tip + e.dx; val y = o.base + e.r * 1.4f
        if (kind == Kind.Spray) repeat(3 + Random.nextInt(3)) { drops += Drop(kind, e.r * rnd(.7f, 1.2f), x + rnd(-5f, 5f), y + rnd(-1f, 5f), rnd(0f, 30f), rnd(-11f, 11f), 0f, 0f) }
        else drops += Drop(kind, e.r, x, y, 12f, 0f, 0f, rnd(-1f, 1f))
    }
    private fun splash(d: Drop) {
        val y = level(d.x); val q = (d.r / 5).coerceIn(0f, 1f)
        hit(d.x, 7 + d.r * d.r * 2.6f, 1 + d.r * .5f)
        val n = if (d.kind == Kind.Spray) 0 else if (d.kind == Kind.Fat) 9 else if (d.r < 2.6f) 2 else 5
        repeat(n) { i ->
            val s = i / (n - 1f) * 2 - 1
            bits += Bit(d.x + s * d.r, y - 1, s * rnd(22f, 44f) * (.5f + q), -rnd(45f, 85f) * (.45f + q * .75f) * (1 - .35f * abs(s)), rnd(.6f, 1.3f) * (.6f + q * .7f))
        }
        rings += Ring(d.x, d.r)
        if (d.r > 2.6f) repeat(ceil(d.r * 1.3f).toInt()) { air += Air(d.x + rnd(-d.r, d.r) * 1.6f, y + rnd(6f, 10 + d.r * 4), rnd(.6f, 1.7f), rnd(0f, 6f), rnd(9f, 18f)) }
    }

    private fun step(dt: Float) {
        val n = max(1, glyphs.size); val mean = n / by(RATE, rh)
        glyphs.forEachIndexed { i, o ->
            val e = emit[i]; val k = e.kind
            if (k != null) {
                e.age += dt
                if (e.age >= e.dur) { release(o, e, k); e.kind = null; e.wait = -ln(1 - Random.nextFloat()) * max(.02f, mean - e.dur) }
            } else {
                if (work > .5f) e.wait -= dt
                if (work > .5f && e.wait <= 0) {
                    val kind = pick()
                    e.kind = kind; e.r = rnd(kind.from, kind.to) * o.big; e.age = 0f; e.dx = rnd(-1.5f, 1.5f) * o.big
                    e.dur = if (kind == Kind.Spray) .05f else (mean * .55f).coerceIn(.22f, 1.7f) * rnd(.8f, 1.2f)
                } else e.wait = min(e.wait, mean * 2.5f)          // a sudden rise of the humidity is seen at once
            }
        }
        for (i in drops.indices.reversed()) {
            val d = drops[i]
            d.age += dt; d.v += G * dt * (if (d.kind == Kind.Spray) .75f else 1f); d.y += d.v * dt; d.x += d.vx * dt
            if (d.y + d.r * .5f >= level(d.x)) { splash(d); drops.removeAt(i); if (d.kind == Kind.Twin) drops += Drop(Kind.Bead, d.r * .45f, d.x, d.y - 13, d.v, 0f, 1f, 0f) }
        }
        for (i in bits.indices.reversed()) { val b = bits[i]; b.v += G * dt; b.x += b.vx * dt; b.y += b.v * dt; if (b.v > 0 && b.y > level(b.x)) { hit(b.x, 2.5f * b.r, 1f); bits.removeAt(i) } }
        rings.forEach { it.age += dt }; rings.removeAll { it.age > .8f }
        air.forEach { it.y -= it.v * dt; it.x += sin(sec * 7 + it.at) * 5 * dt }; air.removeAll { it.y < level(it.x) + 1 }
        // Beads that run down over the dry part.
        if (glyphs.isNotEmpty() && Random.nextFloat() < dt * by(WET, rh) * 1.5f) {
            val i = Random.nextInt(glyphs.size); val o = glyphs[i]; val run = RUNS[o.c]?.random()
            if (run != null) slides += Slide(i, o.c, o.x + o.w * run[0], o.base - o.cap * (1 - run[1]), o.base - o.cap * (1 - run[2]), rnd(1.5f, 2.3f), rnd(5f, 14f))
        }
        for (s in slides) {
            s.stop -= dt
            if (s.stop < 0) { s.y += s.v * dt; s.v += 9 * dt; if (Random.nextFloat() < dt * 1.2f) { s.stop = rnd(.1f, .5f); s.v = rnd(5f, 12f) } }
        }
        slides.removeAll { it.y > it.b || glyphs.getOrNull(it.glyph)?.c != it.c }
        // The surface: every column is a spring that pulls its neighbours, so the waves really travel.
        for (i in 1 until N - 1) speed[i] += (850 * (high[i - 1] + high[i + 1] - 2 * high[i]) - 26 * high[i] - 2.1f * speed[i]) * dt
        for (i in 1 until N - 1) high[i] += speed[i] * dt
        high[0] = high[1]; high[N - 1] = high[N - 2]
    }

    // ---- drawing ----
    /** Draws in a space where the drop has a radius of 1 and its centre at 0, 0. */
    private inline fun DrawScope.unit(x: Float, y: Float, r: Float, crossinline draw: DrawScope.() -> Unit) = withTransform({ translate(x, y); scale(r, r, Offset.Zero) }) { draw() }
    private fun DrawScope.shine() = rotate(28f, Offset(-.36f, -.3f)) { drawOval(Color.White, Offset(-.51f, -.6f), Size(.3f, .6f), .82f) }
    private fun DrawScope.shape(tail: Float, lean: Float = 0f) {     // round below, a tail of any length above
        path.reset(); path.moveTo(lean, -tail)
        path.cubicTo(lean * .6f + .12f, -(1 + tail * .28f), 1f, -.75f, 1f, 0f)
        path.arcTo(Rect(Offset.Zero, 1f), 0f, 180f, false)
        path.cubicTo(-1f, -.75f, lean * .6f - .12f, -(1 + tail * .28f), lean, -tail); path.close()
        drawPath(path, body, .92f)
    }
    private fun DrawScope.drop(d: Drop) = unit(d.x, d.y, d.r) {
        when (d.kind) {
            Kind.Bead, Kind.Spray -> drawCircle(body, 1f, Offset.Zero, .92f)
            Kind.Fat -> { val q = .2f * sin(d.age * 22) * exp(-d.age * 1.6f); drawOval(body, Offset(-1.06f - q, -.94f + q), Size(2.12f + 2 * q, 1.88f - 2 * q), .92f) }
            Kind.Long -> shape(2.6f + min(3.4f, d.age * 9))
            Kind.Bean -> rotate(d.turn * 20 + sin(d.age * 11) * 9, Offset.Zero) { shape(2.1f, .7f * sign(d.turn)) }
            Kind.Twin -> {
                val s = (5 + min(9f, d.age * 26)) / d.r; val thin = 1 - d.age * 3.2f
                drawOval(body, Offset(-1f, -1.08f), Size(2f, 2.16f), .92f)
                if (thin > 0) drawLine(Color(0xFF78BBFF), Offset(0f, -.8f), Offset(0f, -1 - s), .55f * thin)
                unit(0f, -1 - s, .45f) { drawCircle(body, 1f, Offset.Zero, .92f) }
            }
            Kind.Tear -> shape(2.5f)
        }
        if (d.r > 1.5f) shine()
    }
    /** A drop that still hangs from its character: it swells, sags and gets a neck. */
    private fun DrawScope.hang(o: Glyph, e: Hang) {
        val p = e.age / e.dur; val r = e.r * sqrt(p) * .96f
        if (r < .3f) return
        val sag = if (p > .72f) (p - .72f) / .28f else 0f; val y = o.base - .4f + r * (.25f + sag * 1.15f)
        unit(o.tip + e.dx, y, r) {
            val neck = 1 - .72f * sag; val up = (o.base - 1.2f - y) / r; val bend = (o.base - y) / r + .3f * sag
            path.reset(); path.moveTo(-neck, up)
            path.cubicTo(-neck * .7f, bend, -1f, -.8f, -1f, 0f); path.arcTo(Rect(Offset.Zero, 1f), 180f, -180f, false)
            path.cubicTo(1f, -.8f, neck * .7f, bend, neck, up); path.close()
            drawPath(path, body, .92f)
            if (r > 1.5f) shine()
        }
    }

    internal fun drawSea(d: DrawScope) = with(d) {
        val amp = .7f + 1.5f * work
        fun y(x: Float, s: Float = 0f): Float { val a = x + s * 14; return level(x) - s + amp * (sin(a * .058f - sec * 2.6f) + .6f * sin(a * .031f + sec * 1.9f)) }
        fun wave(s: Float) { path.reset(); path.moveTo(X0, 274f); for (i in 0 until N) path.lineTo(X0 + i * DX, y(X0 + i * DX, s)); path.lineTo(270f, 274f); path.close() }
        glyphs.forEachIndexed { i, o -> val e = emit[i]; if (e.kind != null && e.kind != Kind.Spray) hang(o, e) }
        for (x in drops) drop(x)
        wave(3f); drawPath(path, Blue, .17f)
        wave(0f); drawPath(path, deep, .5f)
        path.reset(); for (i in 0 until N) { val x = X0 + i * DX; if (i == 0) path.moveTo(x, y(x)) else path.lineTo(x, y(x)) }
        drawPath(path, Color(0xFFA9D6FF), .75f, Stroke(1.1f))
        for (r in rings) { val q = r.age / .8f; val a = 3 + r.r * 6 * q; val b = .8f + r.r * 1.1f * q; drawOval(Color(0xFFBFE0FF), Offset(r.x - a, level(r.x) + 4 - b), Size(2 * a, 2 * b), .55f * (1 - q), Stroke(1f)) }
        for (a in air) drawCircle(Color(0xFFBFE0FF), a.r, Offset(a.x, a.y), .6f, Stroke(.6f))
        for (b in bits) drawCircle(Color(0xFFA9D6FF), b.r, Offset(b.x, b.y), .9f)
        if (work < .4f) repeat(3) { i ->
            val f = (sec / 3.6f + i / 3f) % 1
            z.color = Dim.copy(alpha = (1 - work / .4f) * sin(PI.toFloat() * f) * .8f).toArgb(); z.textSize = 9 + 8 * f
            drawContext.canvas.nativeCanvas.drawText("z", 190 + 18 * f + 2 * sin(f * 9), 78 - 22 * f, z)
        }
    }

    internal fun drawWet(d: DrawScope) = with(d) {
        val wet = by(WET, rh)
        glyphs.forEachIndexed { i, o ->
            val lv = (wet + BIAS[i % 6] * (1 - abs(2 * wet - 1)) * 1.6f + .012f * sin(sec * .9f + i * 2)).coerceIn(0f, 1.1f); val edge = o.base - o.cap * lv
            val flip = if (lv > 1.02f) -3 else 1; val steps = ceil((o.w + 2) / 1.5f).toInt()
            fun line(x: Float) = edge + flip * (1.9f * sin(x * .34f + i * 1.7f + sec * .5f) + 1.2f * sin(x * .8f - sec * .8f + i))
            path.reset(); path.moveTo(o.x - 1, o.base + 3); for (n in 0..steps) { val x = o.x - 1 + n * 1.5f; path.lineTo(x, line(x)) }
            path.lineTo(o.x - 1 + steps * 1.5f, o.base + 3); path.close()
            drawPath(path, Brush.verticalGradient(0f to Color(0xFF9FD2FF), .25f to Color(0xFF5CACFF), 1f to Color(0xFF2478D8), startY = edge, endY = o.base + 1))
            path.reset(); for (n in 0..steps) { val x = o.x - 1 + n * 1.5f; if (n == 0) path.moveTo(x, line(x)) else path.lineTo(x, line(x)) }
            drawPath(path, Color(0xFFEAF6FF), .9f, Stroke(1.1f))
            // Damp zone right above the water line, then single beads on the dry part.
            drawRect(Brush.verticalGradient(listOf(Color(0x005CACFF), Color(0x665CACFF)), edge - 9, edge), Offset(o.x - 1, edge - 9), Size(o.w + 2, 11f))
            if (o.c != '.') repeat((4 + wet * 26).roundToInt()) { j ->
                val x = o.x + o.w * hash(i * 31 + j + 1); val y = o.base - o.cap * hash(i * 57 + j * 3 + 2); val r = (.8f + 1.5f * hash(j + i * 7)) * o.big
                if (y <= edge - 2) unit(x, y, r) { drawCircle(body, 1f, Offset.Zero, .95f); drawCircle(Color.White, .25f, Offset(-.3f, -.35f), .9f) }
            }
        }
        for (s in slides) {
            drawLine(Brush.verticalGradient(listOf(Color(0x005CACFF), Color(0xCC5CACFF)), s.a, s.y), Offset(s.x, s.a), Offset(s.x, s.y), s.r * 1.1f)
            unit(s.x, s.y, s.r) { shape(1.7f); shine() }
        }
        // A band of light that passes over the wet characters.
        val at = sec * 42 % 420 - 60
        drawRect(Brush.linearGradient(listOf(Color(0x00FFFFFF), Color(0x55FFFFFF), Color(0x00FFFFFF)), Offset(at, 0f), Offset(at + 34, 12f)), Offset(at - 10, 60f), Size(60f, 130f), wet)
    }

    /** Keeps only what lies on the ink of the reading. */
    internal fun cut(d: DrawScope) = with(d) {
        val own = own?.takeIf { it.isAttached } ?: return@with
        for (n in 0..1) { val at = at[n]?.takeIf { it.isAttached }; val t = text[n]; if (at != null && t != null) drawText(t, Color.White, own.localPositionOf(at, Offset.Zero)) }
    }
}
private val BIAS = floatArrayOf(-.07f, .08f, 0f, .05f, -.03f, .06f)
private val CUT = Paint().apply { blendMode = BlendMode.DstIn }

/** True while nothing may move: no connection, or animations are switched off on the phone. */
@Composable
fun stands(offline: Boolean): Boolean {
    val resolver = LocalContext.current.contentResolver
    return offline || remember { Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
}

private inline fun DrawScope.scene(draw: DrawScope.(Offset, Float) -> Unit) {
    val edge = 8.dp.toPx(); val u = (minOf(size.width, size.height * 1.12f) - 2 * edge) / 262
    draw(Offset(size.width / 2 - 150 * u, edge - 19 * u), u)
}

/** Behind the reading: hanging and falling drops, and the pool. */
@Composable
fun Water(s: State, still: Boolean, sea: Sea, modifier: Modifier) {
    LaunchedEffect(still) { while (!still) withFrameNanos { sea.frame.longValue = it } }      // sleeps while the app is not on screen
    val ring = remember { Path().apply { addOval(Rect(Offset(150f, 150f), 116f)) } }
    Canvas(modifier.onGloballyPositioned { sea.own = it }) {
        val now = sea.frame.longValue
        scene { zero, u ->
            sea.measure(zero, u, density, fontScale)
            sea.advance(now, still, s.drying, s.rh ?: 30f)
            withTransform({ translate(zero.x, zero.y); scale(u, u, Offset.Zero); clipPath(ring) }) { sea.drawSea(this) }
        }
    }
}

/** On top of the reading: the wet part of the characters. */
@Composable
fun Wet(s: State, sea: Sea, modifier: Modifier) = Canvas(modifier) {
    sea.frame.longValue
    if (s.rh != null) scene { zero, u ->
        val all = Rect(Offset.Zero, size); val c = drawContext.canvas
        c.saveLayer(all, Paint())
        withTransform({ translate(zero.x, zero.y); scale(u, u, Offset.Zero) }) { sea.drawWet(this) }
        c.saveLayer(all, CUT); sea.cut(this); c.restore()
        c.restore()
    }
}

/** The fan turns slower in dry air and faster in humid air. */
@Composable
fun Fan(on: Boolean, rh: Float?, still: Boolean) {
    val turn = remember { floatArrayOf(0f, 0f) }; val frame = remember { mutableLongStateOf(0L) }
    val goal by rememberUpdatedState(if (on) by(SPIN, rh ?: 45f) else 0f)
    LaunchedEffect(still) {
        var last = 0L
        while (!still) withFrameNanos {
            val dt = if (last == 0L) 0f else ((it - last) / 1e9f).coerceIn(0f, .05f); last = it
            turn[0] += (goal - turn[0]) * (1 - exp(-1.1f * dt)); turn[1] = (turn[1] + turn[0] * 360 * dt) % 360
            if (turn[0] > .004f) frame.longValue = it
        }
    }
    val color = if (on) Blue else Dim
    val blade = remember { Path() }
    Canvas(Modifier.size(26.dp)) {
        frame.longValue
        val r = size.minDimension / 2
        repeat(3) { k ->
            rotate(turn[1] + k * 120f) {
                blade.reset(); blade.moveTo(center.x, center.y)
                blade.cubicTo(center.x - r * 0.55f, center.y - r * 0.45f, center.x - r * 0.35f, center.y - r * 1.05f, center.x + r * 0.2f, center.y - r)
                blade.cubicTo(center.x + r * 0.7f, center.y - r * 0.85f, center.x + r * 0.35f, center.y - r * 0.3f, center.x, center.y)
                drawPath(blade, color)
            }
        }
        drawCircle(Card, r * 0.2f)
        drawCircle(color, r * 0.12f)
    }
}
