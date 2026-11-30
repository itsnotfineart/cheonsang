package kr.inf.cheonsang.mixin.client;

import com.llamalad7.mixinextras.sugar.Local;
import kr.inf.cheonsang.client.BinocState;
import net.minecraft.client.renderer.entity.layers.PlayerItemInHandLayer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * 2.1.0-dev10: 바닐라는 눈에 댄 망원경을 든 손 쪽 눈으로 2.5px 옮김 (한 눈용).
 * 쌍안경은 두 눈 가운데 대칭 → 옮기지 않음.
 */
@Mixin(PlayerItemInHandLayer.class)
public abstract class PlayerItemInHandLayerMixin {
    @ModifyArg(method = "renderItemHeldToEye",
            at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/PoseStack;translate(FFF)V"), index = 0)
    private float cheonsang$binocCentered(float x, @Local(argsOnly = true) AvatarRenderState state) {
        return ((BinocState) state).cheonsang$binocOnEye() ? 0.0F : x;
    }
}
