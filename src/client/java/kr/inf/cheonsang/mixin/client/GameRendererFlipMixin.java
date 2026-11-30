package kr.inf.cheonsang.mixin.client;

import kr.inf.cheonsang.client.TelescopeView;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.state.GameRenderState;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

/**
 * 2.1.0-dev5: 설치 망원경 상 방향 뒤집기 — 화면 후처리 목록 끝에 뒤집기 효과를 붙임 (설정에서 켰을 때, 확대 중일 때만).
 * 2.1.0-dev6: getRequestedPostEffects() 는 크래시 리포트용이라 효과가 없었음 → 이번 프레임 상태(extract)의 목록에 직접 넣음.
 * 효과를 못 불러왔으면 (failedPostEffects) 이름표·선도 뒤집지 않게 TelescopeView 에 알림
 */
@Mixin(GameRenderer.class)
public abstract class GameRendererFlipMixin {
    @Shadow @Final private GameRenderState gameRenderState;
    @Shadow @Final private List<Identifier> failedPostEffects;

    @Inject(method = "extract", at = @At("RETURN"))
    private void cheonsang$flip(DeltaTracker dt, boolean b, CallbackInfo ci) {
        Identifier id = TelescopeView.flipEffectWanted();
        if (id == null) return;
        boolean failed = failedPostEffects.contains(id);
        TelescopeView.setFlipFailed(failed);
        if (failed) return;
        List<Identifier> out = gameRenderState.requestedPostEffects;
        if (!out.contains(id)) out.add(id);
    }
}
