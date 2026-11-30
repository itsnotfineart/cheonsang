package kr.inf.cheonsang.client

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import com.mojang.math.Axis
import kr.inf.cheonsang.Cheonsang
import kr.inf.cheonsang.Equipment
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState
import net.minecraft.client.renderer.feature.ModelFeatureRenderer
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.state.level.CameraRenderState
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.resources.Identifier
import net.minecraft.world.phys.Vec3
import org.joml.Matrix4f

/**
 * 2.1.0 설치 망원경 렌더러 (블록 엔티티). 모양은 assets/cheonsang/scopes/<이름>.json (_tools/make_scope_models.py — 아이템 아이콘과 같은 정의).
 * 묶음: base 고정 · yaw 방위각만 · tube 방위각+고도. 방향 = 블록 엔티티 yaw·pitch.
 * 2.1.0-dev3: 끊김 없이 — 내가 쓰는 망원경은 내 시선을 바로, 남의 것은 받은 방향으로 부드럽게 따라감. 아래로는 30° 까지
 */
class ScopeRenderer : BlockEntityRenderer<Equipment.ScopeEntity, ScopeRenderer.State> {
    class State : BlockEntityRenderState() {
        var yaw = 0f
        var pitch = 0f
        var name = "scope_80"
        var key = 0L
    }

    override fun createRenderState() = State()

    override fun extractRenderState(be: Equipment.ScopeEntity, s: State, partialTick: Float, camera: Vec3, crumbling: ModelFeatureRenderer.CrumblingOverlay?) {
        super.extractRenderState(be, s, partialTick, camera, crumbling)
        s.name = "scope_" + ((be.blockState.block as? Equipment.ScopeBlock)?.apertureMm ?: 80)
        val p = Minecraft.getInstance().player
        val mine = p != null && TelescopeView.active && TelescopeView.mode == TelescopeView.Mode.MOUNT && TelescopeView.mountPos == be.blockPos
        val key = be.blockPos.asLong()
        s.key = key
        val now = System.nanoTime()
        val sm = smooth.getOrPut(key) { floatArrayOf(be.yaw, be.pitch, 0f) }
        if (mine) {  // 내 것: 내 시선 그대로 (틱 사이도 이어서)
            sm[0] = p.getViewYRot(partialTick); sm[1] = p.getViewXRot(partialTick).coerceAtMost(Equipment.MAX_DOWN)
        } else {     // 남의 것: 받은 방향으로 지수 감쇠 (약 0.1초)
            val dt = ((now - (lastNanos[key] ?: now)) / 1e9).toFloat().coerceIn(0f, 0.25f)
            val k = 1f - kotlin.math.exp(-dt * 14f)
            var dy = (be.yaw - sm[0]) % 360f; if (dy > 180f) dy -= 360f; if (dy < -180f) dy += 360f
            sm[0] += dy * k; sm[1] += (be.pitch - sm[1]) * k
        }
        lastNanos[key] = now
        s.yaw = sm[0]; s.pitch = sm[1].coerceIn(-90f, Equipment.MAX_DOWN)
    }

    override fun submit(s: State, pose: PoseStack, out: SubmitNodeCollector, camera: CameraRenderState) {
        val sp = ScopeMount.spec(s.name) ?: return
        val light = s.lightCoords
        // 2.1.0-dev7: 묶음 행렬은 ScopeMount (경위대·적도의 공통, 서는 자리 계산과 같음)
        val fr = ScopeMount.frames(sp, s.key, s.yaw, s.pitch, animate = true)
        for (g in 0..3) {
            pose.pushPose()
            if (g != ScopeMount.BASE) pose.mulPose(fr[g])
            for (part in sp.parts) {
                if (part.g != g) continue
                val r = part.rot
                if (r != null) {
                    pose.pushPose()
                    pose.translate(r.third[0] / 16f, r.third[1] / 16f, r.third[2] / 16f)
                    if (part.legYaw != null) pose.mulPose(Matrix4f().rotationY(Math.toRadians(part.legYaw.toDouble()).toFloat()).rotateX(Math.toRadians(part.legTilt.toDouble()).toFloat()))
                    else pose.mulPose(Matrix4f().rotation(when (r.second) { 'x' -> Axis.XP; 'y' -> Axis.YP; else -> Axis.ZP }.rotationDegrees(r.first)))
                    pose.translate(-r.third[0] / 16f, -r.third[1] / 16f, -r.third[2] / 16f)
                }
                out.submitCustomGeometry(pose, RenderTypes.entitySolid(part.tex)) { p, v -> cuboid(p, v, part.f, part.t, light) }
                if (r != null) pose.popPose()
            }
            pose.popPose()
        }
    }

    override fun shouldRenderOffScreen() = true

    companion object {
        private val smooth = HashMap<Long, FloatArray>()
        private val lastNanos = HashMap<Long, Long>()
        /** 픽셀 단위 상자 (1 = 1/16 블록). 면마다 텍스처를 면 크기만큼 (블록처럼 늘리지 않고 잘라 씀) */
        fun cuboid(p: PoseStack.Pose, v: VertexConsumer, f: FloatArray, t: FloatArray, light: Int) {
            val a = f[0] / 16; val b = f[1] / 16; val c = f[2] / 16; val d = t[0] / 16; val e = t[1] / 16; val g = t[2] / 16
            fun q(nx: Float, ny: Float, nz: Float, w: Float, h: Float, vararg c4: Float) {
                val uw = (w * 16).coerceIn(0.5f, 16f) / 16; val vh = (h * 16).coerceIn(0.5f, 16f) / 16
                val uv = floatArrayOf(0f, vh, uw, vh, uw, 0f, 0f, 0f)
                for (i in 0 until 4) v.addVertex(p, c4[i * 3], c4[i * 3 + 1], c4[i * 3 + 2]).setColor(-1).setUv(uv[i * 2], uv[i * 2 + 1])
                    .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(p, nx, ny, nz)
            }
            // 바깥에서 볼 때 반시계 (뒷면은 잘림 — 앞뒤 두 번 그리던 dev2 방식은 같은 자리 두 면이라 깜빡일 수 있어 뺌)
            q(0f, 0f, -1f, d - a, e - b, d, b, c, a, b, c, a, e, c, d, e, c)
            q(0f, 0f, 1f, d - a, e - b, a, b, g, d, b, g, d, e, g, a, e, g)
            q(-1f, 0f, 0f, g - c, e - b, a, b, c, a, b, g, a, e, g, a, e, c)
            q(1f, 0f, 0f, g - c, e - b, d, b, g, d, b, c, d, e, c, d, e, g)
            q(0f, 1f, 0f, d - a, g - c, a, e, g, d, e, g, d, e, c, a, e, c)
            q(0f, -1f, 0f, d - a, g - c, a, b, c, d, b, c, d, b, g, a, b, g)
        }
    }
}
