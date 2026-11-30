package kr.inf.cheonsang.client

import kr.inf.cheonsang.L
import kr.inf.cheonsang.Telescope
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component
import kr.inf.cheonsang.astro.Mat3
import kr.inf.cheonsang.astro.Vec3
import kr.inf.cheonsang.client.sky.CheonsangSky
import net.minecraft.util.Mth
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * 망원경으로 보는 상태 (클라이언트).
 * - 우클릭: 켜기/끄기, 휠: 접안 (×1 + 40~3mm 11단계), Shift+휠: 대물 구경 50~305mm (1.7.0). 바뀔 때 0.2초 동안 부드럽게 넘어감
 * - ×1: 평소 시야 그대로 조준선·이름·좌클릭 정보만 (둥근 시야 없음, 추적 없음)
 * - 배율 → 시야각 = 기본 시야 / 배율, 마우스 감도도 배율만큼 줄임 (믹스인)
 * - 한계등급 = 맨눈 + 구경 이득 (Optics.gain), 최대 13등, Gaia 별 팩 있으면 15.2등 (9등 넘는 별은 DeepStars — Tycho-2·Gaia 실측)
 * - 손에서 놓으면 자동으로 꺼짐
 * - 적도의 (0.1.3-b): 켜져 있는 동안 시점이 하늘과 같이 돌아 별이 화면에 멈춰 있음. 마우스로 돌리면 그 자리를 새로 따라감
 */
object TelescopeView {
    /** 1.7.0: 배율 단계 = ×1 + 접안마다 (대물 초점 ÷ 접안 초점, 구경을 바꾸면 같이 바뀜). 전자줌 없앰 */
    private var levelsVersion = -1
    private var levelsCache = DoubleArray(Optics.EYEPIECES.size + 1) { 1.0 }
    @JvmStatic
    val LEVELS: DoubleArray
        get() {
            if (levelsVersion != Optics.version) {
                levelsCache = DoubleArray(Optics.EYEPIECES.size + 1) { if (it == 0) 1.0 else Optics.magnification(it - 1) }
                levelsVersion = Optics.version
            }
            return levelsCache
        }
    const val OPTICAL_MAX = 100_000.0
    private const val SWITCH_NANOS = 200_000_000L
    /** 1.7.0: 본체 별 13등까지 (DeepStars) · 1.8.0: Gaia 별 팩 있으면 15.2등 */
    @JvmStatic
    val MAX_LIMIT: Float get() = if (kr.inf.cheonsang.client.sky.DeepStars.packAvailable()) 15.2f else 13.0f

    @JvmStatic
    var active = false
        private set

    /** 지금 단계 (LEVELS 번호) */
    var level = 1
        private set
    private var fromZoom = LEVELS[1]
    private var switchStart = 0L

    /** 2.1.0: 무엇으로 보는 중 — 디버그 망원경(손) · 쌍안경 · 설치 망원경 */
    enum class Mode { HAND, BINOC, MOUNT }
    @JvmStatic
    var mode = Mode.HAND
        private set
    /** 설치 망원경 자리 (MOUNT 일 때) */
    var mountPos: net.minecraft.core.BlockPos? = null
        private set
    /** 2.1.0-dev2: 설치 망원경 뒤에 선 자리 (보는 동안 고정) */
    private var standAt: net.minecraft.world.phys.Vec3? = null
    private var lastAimYaw = Float.NaN
    private var lastAimPitch = Float.NaN
    private var aimTick = 0
    /** 쌍안경: 배율 고정 */
    private var fixedZoom: Double? = null
    const val BINOC_ZOOM = 10.0
    const val BINOC_APERTURE = 50

    /** 지금 배율 — 단계가 바뀐 뒤 0.2초 동안 이전 배율에서 로그 비율로 넘어감 */
    @JvmStatic
    val zoom: Double
        get() {
            fixedZoom?.let { return it }
            val to = LEVELS[level]
            val t = ((System.nanoTime() - switchStart).toDouble() / SWITCH_NANOS).coerceIn(0.0, 1.0)
            if (t >= 1.0) return to
            val e = t * t * (3 - 2 * t)
            return kotlin.math.exp(kotlin.math.ln(fromZoom) + (kotlin.math.ln(to) - kotlin.math.ln(fromZoom)) * e)
        }

    /** 확대해서 보는 중 (×1 이 아님) — 해·달 실제 크기, 자세한 달 지도, 사진 등 */
    @JvmStatic
    val magnifying get() = active && (fixedZoom?.let { it > 1.01 } ?: (level > 0))

    /** 2.1.0-dev12: 하늘을 장비로 보는 중 — 쌍안경 ×1 은 맨눈과 같게 (선·이름 등 HUD 는 active 그대로) */
    @JvmStatic
    val optical get() = active && (mode != Mode.BINOC || magnifying)

    /** 2.1.0-dev12: 심원천체 그리기 단계 (−1 = 맨눈). 쌍안경은 디버그 망원경 단계가 남아 있으면 안 되니 ×10 에 가장 가까운 단계 */
    @JvmStatic
    fun skyLevel(): Int = when {
        !optical -> -1
        mode == Mode.BINOC -> LEVELS.indices.minBy { kotlin.math.abs(kotlin.math.ln(LEVELS[it] / BINOC_ZOOM)) }
        else -> level
    }

    /** 광학 배율 (전자줌 빼고) — 한계등급·성운·은하수 곡선은 이것으로 */
    @JvmStatic
    val opticalZoom: Double get() = zoom.coerceAtMost(OPTICAL_MAX)

    /** 지금 보이는 한계등급 */
    fun limit(naked: Float): Float =
        if (!optical) naked else (naked + Optics.gain(opticalZoom).toFloat()).coerceAtMost(MAX_LIMIT).coerceAtLeast(naked)

    /** 1.2.0 (O2): 망원경을 손(주·보조)에 들고 있는지 — 큰 그림 미리 올리기 */
    fun held(): Boolean {
        val p = Minecraft.getInstance().player ?: return false
        return p.mainHandItem.`is`(Telescope.ITEM) || p.offhandItem.`is`(Telescope.ITEM)
    }

    fun register() {
        Telescope.clientToggle = { if (!active || mode == Mode.HAND) toggle() }
        kr.inf.cheonsang.Equipment.clientBinoculars = { toggleBinoc() }
        ClientTickEvents.END_CLIENT_TICK.register { mc ->
            val p = mc.player
            if (!active) return@register
            when (mode) {
                Mode.HAND -> if (p == null || (!p.mainHandItem.`is`(Telescope.ITEM) && !p.offhandItem.`is`(Telescope.ITEM))) off()
                Mode.BINOC -> if (p == null || (!p.mainHandItem.`is`(kr.inf.cheonsang.Equipment.BINOCULARS) && !p.offhandItem.`is`(kr.inf.cheonsang.Equipment.BINOCULARS))) off()
                // 설치 망원경: 웅크리기로 나옴 (멀어지거나 망원경이 없어지면 서버가 끊음)
                Mode.MOUNT -> if (p == null) off() else if (mc.options.keyShift.isDown && mc.gui.screen() == null) leaveMount() else {
                    // 2.1.0-dev2: 망원경 뒤 자리에 고정 (걷기·점프 막음)
                    clampPitch()
                    // 2.1.0-dev3·dev4: 돌아서도 늘 접안렌즈 쪽에 서게 — 망원경 둘레를 따라 옮김 (막힌 자리면 그대로).
                    // dev4: 바닥에 붙임 — 새 자리 발밑이 비었으면 붙잡지 않고 풀어서 떨어지게
                    // 2.1.0-dev5: 발밑이 비면 붙잡지 않고 떨어지게 둠 → 서야 할 자리에서 옆 1.5·아래 1.5블록 넘게 멀어지면 풀림 (dev4 의 즉시 풀기 뺌)
                    // 2.1.0-dev6: 접안 자리 바닥을 2칸 아래까지 찾음, 못 찾으면 지금 자리 유지. 멀어짐은 실제로 선 자리 기준, 들어간 뒤 0.5초는 판정 안 함
                    // 2.1.0-dev8: 멀어짐은 "직전에 세워 둔 자리 ↔ 지금 몸" 으로 먼저 잼 — 접안렌즈가 옮겨 가서 자리가 바뀐 건 멀어짐이 아님 (적도의 자오선 넘김에서 풀리던 것)
                    val prev = standAt
                    if (++mountTicks > 10 && prev != null && (kotlin.math.hypot(p.x - prev.x, p.z - prev.z) > 1.5 || prev.y - p.y > 1.5)) { leaveMount(); return@register }
                    mountPos?.let { mp -> eyeSpot(p, mp, Optics.apertureMm.toInt(), p.yRot, p.xRot)?.let { s -> standAt = s } }
                    val st = standAt
                    val hold = st != null && hasFloor(p, st.x, st.y, st.z)
                    if (hold) standAt?.let { s -> if (p.position().distanceToSqr(s) > 1e-4) p.setPos(s.x, s.y, s.z); p.setDeltaMovement(0.0, kotlin.math.min(0.0, p.deltaMovement.y), 0.0) }
                    else p.setDeltaMovement(0.0, p.deltaMovement.y, 0.0)
                    // 시선을 서버로 (2틱마다, 바뀌었을 때만) → 경통이 따라 돎 (다른 사람 화면은 렌더러가 부드럽게 이음)
                    if (++aimTick % 2 == 0 && (kotlin.math.abs(p.yRot - lastAimYaw) > 0.3f || kotlin.math.abs(p.xRot - lastAimPitch) > 0.3f)) {
                        lastAimYaw = p.yRot; lastAimPitch = p.xRot
                        val pos = mountPos
                        if (pos != null && net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.canSend(kr.inf.cheonsang.Equipment.AIM))
                            net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(kr.inf.cheonsang.Equipment.Aim(pos, p.yRot, p.xRot))
                    }
                }
            }
        }
    }

    /** 지난번 추적 때의 하늘 회전 (J2000 → 월드) */
    private var trackMat: Mat3? = null

    /**
     * 적도의: 프레임마다 (마우스 처리 직전) 지금 보는 방향을 지난 하늘 기준 J2000 방향으로 되돌린 뒤
     * 지금 하늘로 다시 보내서, 그만큼 시점을 돌린다. 마우스로 돌린 양은 다음 프레임부터 그대로 따라감.
     */
    @JvmStatic
    fun track() = Safety.run(Safety.TELESCOPE, Unit) { trackNow() }

    /**
     * 1.1.3 추적 고정: 고른 천체 방향으로 시점을 바로 맞춤 (행성·달처럼 별 사이를 움직이는 것도 가운데에 붙잡음).
     * 지평선 아래로 지면 해제.
     */
    private fun lockNow(): Boolean {
        val t = TelescopeHud.locked ?: return false
        val p = Minecraft.getInstance().player ?: return false
        if (!active) { TelescopeHud.locked = null; return false }
        // 1.4.0: 대상 방향을 이번 프레임 하늘로 옮겨서 맞춤 (지난 프레임 기준이면 한 프레임 늦어 고배율에서 떨림)
        val now = CheonsangSky.skyMatNow()
        val w = t.dir()?.normalized()?.let { if (now != null && CheonsangSky.isActive()) CheonsangSky.toNow(it, now).normalized() else it }
            ?.let { TelescopeHud.drawnDir(t, it) }  // 1.5.2.1: 그려진(굴절 후) 위치를 가운데에
        if (w == null || w.y < -0.02) {
            TelescopeHud.locked = null
            p.sendOverlayMessage(Component.literal(L.t("cheonsang.telescopeview.1")))
            return false
        }
        val yaw = Math.toDegrees(atan2(-w.x, w.z)).toFloat()
        val pitch = Math.toDegrees(asin((-w.y).coerceIn(-1.0, 1.0))).toFloat()
        setView(p, yaw, pitch)
        trackMat = null
        return true
    }

    /** 1.1.3: 추적 중엔 마우스로 시점이 안 움직임. 크게 움직이면 추적 해제. 반환 true = 마우스 움직임 버림 */
    @JvmStatic
    fun consumeMouse(dx: Double, dy: Double): Boolean {
        if (TelescopeHud.locked == null || !active) return false
        if (kotlin.math.hypot(dx, dy) > 60.0) {
            TelescopeHud.locked = null
            Minecraft.getInstance().player?.sendOverlayMessage(Component.literal(L.t("cheonsang.telescopeview.2")))
            return false
        }
        return true
    }

    private fun trackNow() {
        if (lockNow()) return
        val p = Minecraft.getInstance().player
        if (!magnifying || p == null || !CheonsangSky.isActive()) { trackMat = null; return }
        // 1.4.0: 이번 프레임 시각의 하늘 행렬 (전: 지난 프레임 skyMat3 → 한 프레임 늦고 프레임 간격이 들쭉날쭉하면 떨림)
        val cur = CheonsangSky.skyMatNow() ?: return
        val prev = trackMat
        trackMat = cur
        if (prev == null || prev.m.contentEquals(cur.m)) return
        val yaw = Math.toRadians(p.yRot.toDouble()); val pitch = Math.toRadians(p.xRot.toDouble())
        val v = Vec3(-sin(yaw) * cos(pitch), -sin(pitch), cos(yaw) * cos(pitch))
        val m = prev.m // 회전행렬이라 전치 = 역행렬
        val j = Vec3(m[0] * v.x + m[3] * v.y + m[6] * v.z, m[1] * v.x + m[4] * v.y + m[7] * v.z, m[2] * v.x + m[5] * v.y + m[8] * v.z)
        val w = cur * j
        // 천정(고도 약 84° 이상) 근처에서는 좌우 방향이 정해지지 않음 → 하늘이 조금만 움직여도 그 방향으로 좌우가 확 꺾임 (0.1.3 수정).
        // 이때는 위아래만 따라가고 좌우는 그대로. 그 밖에서도 한 프레임에 5° 넘게는 안 돌림
        val dYaw = if (cos(pitch) < 0.1 || kotlin.math.hypot(w.x, w.z) < 0.1) 0f
            else Mth.wrapDegrees(Math.toDegrees(atan2(-w.x, w.z)) - p.yRot).toFloat().coerceIn(-5f, 5f)
        val newPitch = Math.toDegrees(asin((-w.y).coerceIn(-1.0, 1.0))).coerceIn(-90.0, 90.0).toFloat()
        setView(p, p.yRot + dYaw, newPitch)
    }

    /**
     * 시점을 (yaw, pitch) 로. 이전 프레임 값(yRotO·xRotO)도 같은 만큼 옮겨 보간 끊김 없음.
     * 1.4.0: yaw 를 −180~180 으로 접어 둠 — 오래 돌면 float 값이 커져 소수 자리가 모자라 ×1000 에서 떨림
     */
    private fun setView(p: net.minecraft.world.entity.player.Player, yaw: Float, pitch: Float) {
        val wrapped = Mth.wrapDegrees(yaw)
        val oldOffset = p.yRotO - p.yRot
        val dPitch = pitch - p.xRot
        p.setYRot(wrapped)
        p.yRotO = wrapped + oldOffset
        p.setXRot(pitch); p.xRotO += dPitch
    }

    /** 1.0.0a /cbench: 망원경 켜기·끄기와 배율 단계를 바로 정함 (넘어가는 0.2초 없음) */
    internal fun benchSet(on: Boolean, lvl: Int) {
        active = on
        level = lvl.coerceIn(0, LEVELS.size - 1)
        fromZoom = LEVELS[level]; switchStart = 0L
    }

    /** 1.5.4 /cfind … true: 망원경을 손에 들고 있으면 켬 (이미 켜져 있으면 그대로). 켜졌으면 true */
    fun ensureOn(): Boolean {
        if (active) return true
        if (!held()) return false
        toggle()
        return active
    }

    /** 1.5.4: 시점을 월드 방향으로 돌림 */
    fun lookAt(w0: Vec3) {
        val p = Minecraft.getInstance().player ?: return
        val w = w0.normalized()
        setView(p, Math.toDegrees(atan2(-w.x, w.z)).toFloat(), Math.toDegrees(asin((-w.y).coerceIn(-1.0, 1.0))).toFloat())
        trackMat = null
    }

    /** 2.1.0: 보기 끝 — 구경·배율 원래대로 */
    private fun off() {
        active = false; fixedZoom = null; mode = Mode.HAND; mountPos = null; standAt = null
        Optics.reset(); Visibility.bump()
    }

    /** 2.1.0 쌍안경: 10배·50mm 고정, 휠 안 씀 */
    private fun toggleBinoc() {
        if (active) { if (mode == Mode.BINOC) off(); return }
        mode = Mode.BINOC; fixedZoom = BINOC_ZOOM
        Optics.setAperture(BINOC_APERTURE); Visibility.bump()
        active = true; trackMat = null
    }

    /** 2.1.0 설치 망원경 접속 (서버가 허락): 그 구경, 가장 낮은 배율, 마지막 방향 */
    fun mountEnter(pos: net.minecraft.core.BlockPos, apertureMm: Int, yaw: Float, pitch: Float) {
        // 2.1.0-dev6: 설 자리가 없으면 아무 반응 없이 서버에 나감만 알림 (안내 문구 없음 — 지율님)
        val pl = Minecraft.getInstance().player ?: return
        val spot = eyeSpot(pl, pos, apertureMm, yaw, pitch.coerceAtMost(kr.inf.cheonsang.Equipment.MAX_DOWN)) ?: orbitSpot(pl, pos, yaw) ?: standSpot(pl, pos, yaw)
        if (spot == null) {
            if (net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.canSend(kr.inf.cheonsang.Equipment.LEAVE))
                net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(kr.inf.cheonsang.Equipment.Leave(pos, yaw, pitch))
            return
        }
        if (active) off()
        mode = Mode.MOUNT; mountPos = pos; fixedZoom = null
        Optics.setAperture(apertureMm); Visibility.bump()
        level = 1; fromZoom = LEVELS[1]; switchStart = 0L
        active = true; trackMat = null
        setView(pl, yaw, pitch); standAt = spot; pl.setPos(spot.x, spot.y, spot.z); mountTicks = 0
        lastAimYaw = yaw; lastAimPitch = pitch
    }

    /** 2.1.0-dev2: 망원경 뒤 (보는 방향 반대쪽 1칸) — 막혀 있으면 왼쪽·오른쪽 칸. dev6: 칸마다 바닥을 2칸 아래까지 찾음 */
    private fun standSpot(p: net.minecraft.world.entity.player.Player, pos: net.minecraft.core.BlockPos, yaw: Float): net.minecraft.world.phys.Vec3? {
        val r = Math.toRadians(yaw.toDouble())
        val fx = -kotlin.math.sin(r); val fz = kotlin.math.cos(r)
        val tries = listOf(Pair(-fx, -fz), Pair(-fx - fz, -fz + fx), Pair(-fx + fz, -fz - fx), Pair(fz, -fx), Pair(-fz, fx))
        for ((dx, dz) in tries) {
            val b = net.minecraft.core.BlockPos.containing(pos.x + 0.5 + dx, pos.y + 0.5, pos.z + 0.5 + dz)
            if (b != pos) floorSpot(p, pos, b.x + 0.5, b.z + 0.5)?.let { return it }
        }
        return null
    }

    /** 2.1.0-dev5 상 뒤집기: 설치 망원경 확대 중 + 설정 켬. 굴절(80·127) = 좌우, 반사(200·305) = 180° */
    private fun flipWanted() = TelescopeFilter.flipImage && active && mode == Mode.MOUNT && magnifying
    /** 2.1.0-dev6: 뒤집기 효과를 못 불러왔으면 (믹스인이 알림) 이름표·선도 뒤집지 않음 */
    @JvmStatic var flipFailed = false
    private fun flipping() = flipWanted() && !flipFailed
    @JvmStatic fun flipX() = flipping()
    @JvmStatic fun flipY() = flipping() && Optics.apertureMm >= 200
    private val FLIP_MIRROR = kr.inf.cheonsang.Cheonsang.id("flip_mirror")
    private val FLIP_ROTATE = kr.inf.cheonsang.Cheonsang.id("flip_rotate")
    @JvmStatic fun flipEffectWanted(): net.minecraft.resources.Identifier? = if (!flipWanted()) null else if (Optics.apertureMm >= 200) FLIP_ROTATE else FLIP_MIRROR

    /** 2.1.0-dev4: 매 프레임 (마우스 믹스인) — 설치 망원경은 지평선 아래 30° 까지 */
    @JvmStatic
    fun clampPitch() {
        if (!active || mode != Mode.MOUNT) return
        val p = Minecraft.getInstance().player ?: return
        val m = kr.inf.cheonsang.Equipment.MAX_DOWN
        if (p.xRot > m) { p.xRot = m; p.xRotO = kotlin.math.min(p.xRotO, m) }
    }

    /** 2.1.0-dev6: 들어간 뒤 지난 틱 (처음 0.5초는 멀어짐 판정 안 함) */
    private var mountTicks = 0

    /** (x, y, z) 바로 아래 블록에 밟을 면이 있는지 */
    private fun hasFloor(p: net.minecraft.world.entity.player.Player, x: Double, y: Double, z: Double): Boolean {
        val lv = p.level()
        val below = net.minecraft.core.BlockPos.containing(x, y - 0.01, z)
        return !lv.getBlockState(below).getCollisionShape(lv, below).isEmpty
    }

    /** 2.1.0-dev6: (x, z) 에서 설 높이 — 망원경 층부터 2칸 아래까지 몸이 들어가고 발밑이 있는 첫 높이. 몸이 걸리거나 바닥이 없으면 null */
    private fun floorSpot(p: net.minecraft.world.entity.player.Player, pos: net.minecraft.core.BlockPos, x: Double, z: Double): net.minecraft.world.phys.Vec3? {
        val lv = p.level()
        for (dy in 0 downTo -2) {
            val y = pos.y.toDouble() + dy
            if (!lv.noCollision(p, p.getDimensions(p.pose).makeBoundingBox(x, y, z))) return null
            if (hasFloor(p, x, y, z)) return net.minecraft.world.phys.Vec3(x, y, z)
        }
        return null
    }

    /**
     * 서는 자리: 접안렌즈에서 바깥쪽(굴절 = 경통 뒤, 뉴턴식·돕 = 초점부 옆)으로 0.45블록.
     * 2.1.0-dev7: 접안렌즈 자리는 ScopeMount 가 경통 그림과 같은 계산으로 (적도의는 경통이 극축 둘레로 돌아 자리가 달라짐).
     * 설 데가 없으면 (몸이 걸림·2칸 아래까지 바닥 없음) null
     */
    private fun eyeSpot(p: net.minecraft.world.entity.player.Player, pos: net.minecraft.core.BlockPos, mm: Int, yaw: Float, pitch: Float): net.minecraft.world.phys.Vec3? {
        val sp = ScopeMount.spec("scope_$mm") ?: return null
        val e = ScopeMount.eye(sp, pos, yaw, pitch)
        return floorSpot(p, pos, e[0] + e[3] * 0.45, e[2] + e[4] * 0.45)
    }

    /** 2.1.0-dev3: 망원경 축에서 보는 방향 반대쪽 1.15블록 (둥글게 돎). dev6: 바닥 2칸 아래까지 */
    private fun orbitSpot(p: net.minecraft.world.entity.player.Player, pos: net.minecraft.core.BlockPos, yaw: Float): net.minecraft.world.phys.Vec3? {
        val r = Math.toRadians(yaw.toDouble())
        return floorSpot(p, pos, pos.x + 0.5 + kotlin.math.sin(r) * 1.15, pos.z + 0.5 - kotlin.math.cos(r) * 1.15)
    }

    /** 2.1.0: 서버가 끊음 (멀어짐·망원경 없어짐) */
    fun mountExit(pos: net.minecraft.core.BlockPos) { if (active && mode == Mode.MOUNT && mountPos == pos) off() }

    /** 2.1.0: 웅크리기로 나옴 — 지금 방향을 서버에 남김 */
    private fun leaveMount() {
        val p = Minecraft.getInstance().player
        val pos = mountPos
        if (p != null && pos != null && net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.canSend(kr.inf.cheonsang.Equipment.LEAVE))
            net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(kr.inf.cheonsang.Equipment.Leave(pos, p.yRot, p.xRot))
        off()
    }

    private fun toggle() {
        if (active) { off(); Minecraft.getInstance().player?.sendOverlayMessage(Component.literal(L.t("cheonsang.telescopeview.3"))); return }
        active = !active
        // 1.1.4: 다시 들 때마다 ×1 부터
        // 1.7.0: 켤 때마다 기본 구경 (80mm)
        if (active) { if (Optics.version != levelsVersion || Optics.apIdx != Optics.DEFAULT_APERTURE) { Optics.reset(); Visibility.bump() }; level = 0; fromZoom = LEVELS[0]; switchStart = 0L }
        if (active) firstGuide() else Minecraft.getInstance().player?.sendOverlayMessage(Component.literal(L.t("cheonsang.telescopeview.3")))
    }

    /** 휠 한 칸 (위 = 확대). 망원경이 켜져 있어 휠을 가져갔으면 true */
    @JvmStatic
    fun scroll(amount: Double): Boolean {
        if (!active || amount == 0.0) return false
        if (Minecraft.getInstance().gui.screen() != null) return false  // 1.9.0-dev5: 화면이 열려 있으면 휠은 화면 몫 (발전과제·설정·수첩 목록). 2.1.0-dev11: 쌍안경보다 먼저 검사
        // 2.1.0-dev3: 쌍안경은 휠로 ×1 ↔ ×10
        if (mode == Mode.BINOC) { val to = if (amount > 0) BINOC_ZOOM else 1.0; if (fixedZoom != to) { fromZoom = zoom; switchStart = System.nanoTime(); fixedZoom = to }; return true }
        // 1.7.0: 구경 키(기본 Shift) + 휠 = 대물 구경, 휠만 = 접안 (배율)
        if (mode == Mode.HAND && apertureHeld()) {  // 2.1.0: 구경은 디버그 망원경만 (설치 망원경·쌍안경은 고정)
            val before = zoom
            if (Optics.stepAperture(if (amount > 0) 1 else -1)) {
                Visibility.bump()
                fromZoom = before; switchStart = System.nanoTime()
            }
            return true
        }
        val next = (level + if (amount > 0) 1 else -1).coerceIn(0, LEVELS.size - 1)
        if (next != level) {
            fromZoom = zoom
            switchStart = System.nanoTime()
            level = next
        }
        return true
    }

    /** 1.7.0 구경 키 — 웅크리기와 같은 키면 웅크리기 키 상태로 (같은 키 둘은 한쪽만 눌림 처리될 수 있음) */
    private fun apertureHeld(): Boolean {
        val mc = Minecraft.getInstance()
        val k = TelescopeFilter.apertureKey
        return k.isDown || (k.same(mc.options.keyShift) && mc.options.keyShift.isDown)
    }

    /** 1.7.1 HUD 한 줄 (왼쪽 아래): 대물 구경 · 대물 초점거리 · 접안 초점거리 · 배율 — 예 "80mm · 초점 560mm · 접안 25mm · ×22" */
    fun opticsLine(): String {
        val d = Optics.apertureMm.roundToInt(); val f = Optics.focalMm.roundToInt()
        if (level == 0) return L.t("cheonsang.telescopeview.4", d, f)
        val ep = Optics.EYEPIECES[level - 1]
        val epText = if (ep == ep.roundToInt().toDouble()) "${ep.roundToInt()}mm" else "${ep}mm"
        return L.t("cheonsang.telescopeview.5", d, f, epText, LEVELS[level].roundToInt()) + L.t("cheonsang.telescopeview.seeing", "%.1f".format(Optics.seeingArcsec()))
    }

    /** 1.7.1 U6: 처음 망원경을 켰을 때 조작법 한 번 (채팅, client.json guideShown) */
    private fun firstGuide() {
        if (ClientConfig.guideShown) return
        val mc = Minecraft.getInstance()
        fun k(m: net.minecraft.client.KeyMapping) = m.translatedKeyMessage.string
        mc.player?.sendSystemMessage(Component.literal(
            L.t("cheonsang.telescopeview.6", k(TelescopeFilter.apertureKey)) +
                L.t("cheonsang.telescopeview.7", k(TelescopeFilter.trackKey), k(TelescopeFilter.key))))
        ClientConfig.markGuideShown()
    }
}
