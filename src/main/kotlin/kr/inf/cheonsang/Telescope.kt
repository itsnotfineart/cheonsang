package kr.inf.cheonsang

import net.minecraft.core.Registry
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceKey
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Item
import net.minecraft.world.level.Level

/**
 * 2.1.0: 디버그 망원경 (구경 12종 자유 변경) — 조합법·크리에이티브 탭 없음, /give 로만. 아이템 id 는 그대로 (기존 월드의 손망원경이 이것이 됨).
 * 전: 천체망원경 (망원경 + 석영).
 * 우클릭으로 켜고 끄기 — 보는 화면은 클라이언트에서 ([clientToggle]).
 */
object Telescope {
    /** 클라이언트가 채움: 우클릭했을 때 망원경 보기 켜기/끄기 */
    var clientToggle: (() -> Unit)? = null

    class TelescopeItem(props: Properties) : Item(props) {
        override fun use(level: Level, player: Player, hand: InteractionHand): InteractionResult {
            if (level.isClientSide) clientToggle?.invoke()
            return InteractionResult.SUCCESS
        }
    }

    private val KEY: ResourceKey<Item> = ResourceKey.create(Registries.ITEM, Cheonsang.id("telescope"))

    val ITEM: Item = Registry.register(BuiltInRegistries.ITEM, KEY, TelescopeItem(Item.Properties().setId(KEY).stacksTo(1)))


    fun register() {
        ITEM // 클래스 로딩 시 등록 (2.1.0: 크리에이티브 탭에 안 넣음)
    }
}
