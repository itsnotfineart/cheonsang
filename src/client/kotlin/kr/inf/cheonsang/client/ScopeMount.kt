package kr.inf.cheonsang.client

import com.google.gson.JsonParser
import kr.inf.cheonsang.Cheonsang
import net.minecraft.client.Minecraft
import net.minecraft.resources.Identifier
import org.joml.Matrix4f
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * 2.1.0-dev7 설치 망원경 가대 — 렌더러(ScopeRenderer)와 서는 자리(TelescopeView)가 같은 계산을 씀.
 * 모양은 assets/cheonsang/scopes/<이름>.json (_tools/make_scope_models.py).
 * - altaz (돕소니언): base 고정 · yaw 방위각만 · tube 방위각+고도
 * - eq (독일식 적도의): base 고정 · polar 극축 (월드 위도만큼 기울어 천구 극을 향함) · ra 극축 둘레로 돎 (적위축·균형추) · tube 적위축 둘레로 돎.
 *   시선 방향 → (극축 회전 θ, 극에서 떨어진 각 β). 해가 둘이라 균형추가 아래로 가는 쪽을 고르고, 경계에서 떨리지 않게 10° 여유를 둠 (자오선 넘김)
 * 좌표: 모델은 픽셀(1/16 블록), 행렬은 블록 단위 (블록 모서리 기준)
 */
object ScopeMount {
    class Part(val g: Int, val tex: Identifier, val f: FloatArray, val t: FloatArray, val rot: Triple<Float, Char, FloatArray>?, val legYaw: Float? = null, val legTilt: Float = 0f)
    // 2.1.0-dev9: legYaw·legTilt 가 있으면 (삼각대 다리) 꼭대기 기준 y축 legYaw 돌린 뒤 x축 legTilt 기울임 — 축 하나 회전(rot)은 안 씀
    class Spec(val eq: Boolean, val pivot: FloatArray, val off: Float, val eye: FloatArray, val eyeDir: FloatArray, val parts: List<Part>)
    const val BASE = 0; const val AXIS1 = 1; const val TUBE = 2; const val RA = 3

    private val specs = HashMap<String, Spec?>()
    fun spec(name: String): Spec? = specs.getOrPut(name) {
        try {
            val res = Minecraft.getInstance().resourceManager.getResource(Cheonsang.id("scopes/$name.json")).orElse(null) ?: return@getOrPut null
            val o = res.openAsReader().use { JsonParser.parseReader(it).asJsonObject }
            fun arr(a: com.google.gson.JsonArray) = FloatArray(a.size()) { a[it].asFloat }
            Spec(o.get("mount")?.asString == "eq", arr(o.getAsJsonArray("pivot")), o.get("off")?.asFloat ?: 0f,
                arr(o.getAsJsonArray("eye")), arr(o.getAsJsonArray("eyeDir")),
                o.getAsJsonArray("parts").map { e ->
                    val p = e.asJsonObject
                    val tex = p.get("tex").asString.let { Identifier.parse(it.substringBefore(':') + ":textures/" + it.substringAfter(':') + ".png") }
                    val rot = p.getAsJsonObject("rot")?.let { Triple(it.get("angle").asFloat, it.get("axis").asString[0], arr(it.getAsJsonArray("origin"))) }
                    val ro = p.getAsJsonObject("rot")
                    Part(when (p.get("g").asString) { "base" -> BASE; "yaw", "polar" -> AXIS1; "ra" -> RA; else -> TUBE }, tex, arr(p.getAsJsonArray("from")), arr(p.getAsJsonArray("to")), rot,
                        ro?.get("yaw")?.asFloat, ro?.get("tilt")?.asFloat ?: 0f)
                })
        } catch (e: Exception) { Cheonsang.LOG.warn("Cheonsang: scope model $name", e); null }
    }

    /** 망원경마다 적도의 상태: [0] 자오선 넘김 (0·1), [1] 직전 θ (극을 바로 볼 때 그대로 둠) */
    private val states = HashMap<Long, FloatArray>()
    fun forget(key: Long) { states.remove(key); flipAt.remove(key) }

    /** 보이는 천구 극 (월드: x 동, y 위, z 남). 적도 위(위도 0)는 북쪽 지평선 */
    private fun pole(): Vector3f {
        val lat = Math.toRadians(kr.inf.cheonsang.client.sky.CheonsangSky.latitude.toDouble())
        val s = if (lat < 0) -1.0 else 1.0
        return Vector3f(0f, (s * sin(lat)).toFloat(), (-s * cos(lat)).toFloat())
    }

    /** 2.1.0-dev9: 자오선 넘김을 시작한 때 (나노초) — 렌더러는 이때부터 [FLIP_NANOS] 동안 경통을 돌려 넘김 (전: 한 순간에 바뀜) */
    private val flipAt = HashMap<Long, Long>()
    private const val FLIP_NANOS = 800_000_000L

    /** 묶음별 행렬 (블록 단위, 블록 모서리 → 그 묶음 좌표). g = BASE·AXIS1·TUBE·RA. animate = 자오선 넘김을 돌아가는 모습으로 (렌더러만, 서는 자리는 넘긴 뒤 값) */
    fun frames(sp: Spec, key: Long, yaw: Float, pitch: Float, animate: Boolean = false): Array<Matrix4f> {
        val px = sp.pivot[0] / 16f; val py = sp.pivot[1] / 16f; val pz = sp.pivot[2] / 16f
        val base = Matrix4f()
        if (!sp.eq) {
            val g1 = Matrix4f().translation(px, py, pz).rotateY(Math.toRadians(-yaw.toDouble()).toFloat())
            val g2 = Matrix4f(g1).rotateX(Math.toRadians(pitch.toDouble()).toFloat())
            return arrayOf(base, g1, g2, g1)
        }
        val yr = Math.toRadians(yaw.toDouble()); val pr = Math.toRadians(pitch.toDouble())
        val d = Vector3f((-sin(yr) * cos(pr)).toFloat(), (-sin(pr)).toFloat(), (cos(yr) * cos(pr)).toFloat())
        val q = Quaternionf().rotationTo(Vector3f(0f, 0f, 1f), pole())
        val dl = Quaternionf(q).conjugate().transform(Vector3f(d))   // 극축 좌표 (z = 극)
        val st = states.getOrPut(key) { floatArrayOf(0f, 0f) }
        val n = hypot(dl.x, dl.y)
        val th0 = if (n < 1e-4f) st[1] else atan2(dl.x, -dl.y)
        val beta0 = atan2(n, dl.z)
        // 균형추(RA 좌표 -x)가 아래로: RA 좌표 x 축의 월드 높이 ≥ 0 이 되는 해. 지금 해가 10° 넘게 어긋날 때만 바꿈
        fun xUp(t: Float) = q.transform(Vector3f(cos(t), sin(t), 0f)).y
        val cur = if (st[0] > 0.5f) th0 + Math.PI.toFloat() else th0
        if (xUp(cur) < -0.17f) { st[0] = 1f - st[0]; flipAt[key] = System.nanoTime() }
        val pi = Math.PI.toFloat()
        var th = if (st[0] > 0.5f) th0 + pi else th0
        var beta = if (st[0] > 0.5f) -beta0 else beta0
        st[1] = if (st[0] > 0.5f) th - pi else th
        if (animate) flipAt[key]?.let { t0 ->
            val k = (System.nanoTime() - t0).toFloat() / FLIP_NANOS
            if (k >= 1f) { flipAt.remove(key); return@let }
            val e = k * k * (3f - 2f * k)
            // 넘기기 전 해 (같은 시선, 반대 쪽) 에서 지금 해로: 극축 반 바퀴 · 적위축은 극을 지나 반대로
            val thFrom = if (st[0] > 0.5f) th0 else th0 + pi
            var dth = (th - thFrom) % (2 * pi); if (dth > pi) dth -= 2 * pi; if (dth < -pi) dth += 2 * pi
            th = thFrom + dth * e; beta = -beta + 2 * beta * e
        }
        val g1 = Matrix4f().translation(px, py, pz).rotate(q)
        val ra = Matrix4f(g1).rotateZ(th)
        val tube = Matrix4f(ra).translate(sp.off / 16f, 0f, 0f).rotateX(beta)
        return arrayOf(base, g1, tube, ra)
    }

    /** 접안렌즈 월드 자리 (x, y, z) 와 사람이 설 쪽 수평 방향 (dx, dz, 길이 1) */
    fun eye(sp: Spec, pos: net.minecraft.core.BlockPos, yaw: Float, pitch: Float): DoubleArray {
        val m = frames(sp, pos.asLong(), yaw, pitch)[TUBE]
        val e = m.transformPosition(Vector3f(sp.eye[0] / 16f, sp.eye[1] / 16f, sp.eye[2] / 16f))
        val dir = m.transformDirection(Vector3f(sp.eyeDir[0], sp.eyeDir[1], sp.eyeDir[2]))
        var dx = dir.x.toDouble(); var dz = dir.z.toDouble()
        val l = hypot(dx, dz)
        if (l < 0.3) { val r = Math.toRadians(yaw.toDouble()); dx = sin(r); dz = -cos(r) }   // 거의 위·아래를 향하면 보는 방향 뒤쪽
        else { dx /= l; dz /= l }
        return doubleArrayOf(pos.x + e.x.toDouble(), pos.y + e.y.toDouble(), pos.z + e.z.toDouble(), dx, dz)
    }

}
