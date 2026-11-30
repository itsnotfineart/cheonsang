package kr.inf.cheonsang.mixin.client;

import kr.inf.cheonsang.client.BinocState;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/** 2.1.0-dev10: 쌍안경 표시 칸 */
@Mixin(AvatarRenderState.class)
public abstract class AvatarRenderStateMixin implements BinocState {
    @Unique
    private boolean cheonsang$binoc;

    @Override
    public boolean cheonsang$binocOnEye() {
        return cheonsang$binoc;
    }

    @Override
    public void cheonsang$setBinocOnEye(boolean v) {
        cheonsang$binoc = v;
    }
}
