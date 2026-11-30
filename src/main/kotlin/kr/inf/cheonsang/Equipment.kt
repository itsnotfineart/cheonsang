package kr.inf.cheonsang

import com.mojang.serialization.Codec
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking
import net.minecraft.core.BlockPos
import net.minecraft.core.Registry
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.core.registries.Registries
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.ByteBufCodecs
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.ResourceKey
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.util.datafix.DataFixTypes
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.BlockItem
import net.minecraft.world.item.Item
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.SoundType
import net.minecraft.world.level.block.state.BlockBehaviour
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.saveddata.SavedData
import net.minecraft.world.level.saveddata.SavedDataType
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.shapes.CollisionContext
import net.minecraft.world.phys.shapes.VoxelShape
import java.util.UUID

/**
 * 2.1.0 장비: 설치 망원경 4종 (블록, 구경 고정) · 쌍안경 (10배) · 렌즈 중간 아이템 4종.
 * 설치 망원경: 우클릭 → 그 망원경에 접속 (마지막으로 보던 방향), 마우스로 둘러봄, 웅크리기·멀어지면 나옴.
 * 한 망원경에 한 사람만 — 다른 사람이 쓰는 중이면 우클릭해도 아무 반응 없음.
 * 방향은 블록 엔티티 (망원경마다 yaw, pitch — 저장·주변 동기화, 경통이 그 방향으로 그려짐). 2.1.0-dev2: 쓰는 사람은 망원경 뒤에 서서 고정, 시프트로 풀림
 */
object Equipment {
    // ── 아이템 ──
    /** 클라이언트가 채움: 쌍안경 우클릭 */
    var clientBinoculars: (() -> Unit)? = null

    class BinocularsItem(props: Properties) : Item(props) {
        override fun use(level: Level, player: Player, hand: InteractionHand): InteractionResult {
            if (level.isClientSide) clientBinoculars?.invoke()
            return InteractionResult.SUCCESS
        }
    }

    private fun item(name: String, make: (Item.Properties) -> Item): Item {
        val key = ResourceKey.create(Registries.ITEM, Cheonsang.id(name))
        return Registry.register(BuiltInRegistries.ITEM, key, make(Item.Properties().setId(key)))
    }

    val BINOCULARS: Item = item("binoculars") { BinocularsItem(it.stacksTo(1)) }
    val SMALL_OBJECTIVE: Item = item("small_objective") { Item(it) }
    val MEDIUM_OBJECTIVE: Item = item("medium_objective") { Item(it) }
    val MIRROR: Item = item("mirror") { Item(it) }
    val LARGE_MIRROR: Item = item("large_mirror") { Item(it) }

    // ── 설치 망원경 블록 ──
    /**
     * 2.1.0-dev7: 문처럼 2블록 (아래 = 블록 엔티티·드롭, 위 = 히트박스만). 위·아래 어디를 우클릭해도 같은 망원경.
     * 몸이 부딪히는 건 가운데 기둥만 (접안렌즈 옆에 설 수 있게), 테두리 선택 상자는 넓게.
     * 1칸이던 dev6 이전 망원경은 아래 반쪽으로 읽혀 그대로 남음 (아래 반쪽은 위가 없어도 스스로 없어지지 않음)
     */
    class ScopeBlock(val apertureMm: Int, private val lower: VoxelShape, private val upper: VoxelShape, props: BlockBehaviour.Properties) : Block(props), net.minecraft.world.level.block.EntityBlock {
        init { registerDefaultState(stateDefinition.any().setValue(HALF, net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER)) }
        override fun createBlockStateDefinition(b: net.minecraft.world.level.block.state.StateDefinition.Builder<Block, BlockState>) { b.add(HALF) }
        private fun isUpper(s: BlockState) = s.getValue(HALF) == net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER
        override fun getShape(state: BlockState, level: BlockGetter, pos: BlockPos, ctx: CollisionContext): VoxelShape = if (isUpper(state)) upper else lower
        override fun getCollisionShape(state: BlockState, level: BlockGetter, pos: BlockPos, ctx: CollisionContext): VoxelShape = PIER
        override fun newBlockEntity(pos: BlockPos, state: BlockState): net.minecraft.world.level.block.entity.BlockEntity? = if (isUpper(state)) null else ScopeEntity(pos, state)

        override fun getStateForPlacement(ctx: net.minecraft.world.item.context.BlockPlaceContext): BlockState? {
            val p = ctx.clickedPos
            return if (p.y < ctx.level.maxY && ctx.level.getBlockState(p.above()).canBeReplaced(ctx)) defaultBlockState() else null
        }
        override fun setPlacedBy(level: Level, pos: BlockPos, state: BlockState, by: net.minecraft.world.entity.LivingEntity?, stack: net.minecraft.world.item.ItemStack) {
            level.setBlock(pos.above(), state.setValue(HALF, net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER), 3)
        }
        override fun updateShape(state: BlockState, level: net.minecraft.world.level.LevelReader, ticks: net.minecraft.world.level.ScheduledTickAccess, pos: BlockPos,
                                 dir: net.minecraft.core.Direction, nPos: BlockPos, nState: BlockState, random: net.minecraft.util.RandomSource): BlockState {
            // 위 반쪽: 아래가 없어지면 같이 없어짐
            if (isUpper(state) && dir == net.minecraft.core.Direction.DOWN && !(nState.`is`(this) && !isUpper(nState)))
                return net.minecraft.world.level.block.Blocks.AIR.defaultBlockState()
            return super.updateShape(state, level, ticks, pos, dir, nPos, nState, random)
        }
        override fun playerWillDestroy(level: Level, pos: BlockPos, state: BlockState, player: Player): BlockState {
            if (!level.isClientSide) {
                if (isUpper(state)) {
                    // 위를 부수면 아래도 — 서바이벌은 아래가 드롭, 크리에이티브는 드롭 없이
                    val below = pos.below(); val bs = level.getBlockState(below)
                    if (bs.`is`(this) && !isUpper(bs)) { if (player.isCreative) level.setBlock(below, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 35) else level.destroyBlock(below, true, player) }
                } else {
                    val above = pos.above(); val us = level.getBlockState(above)
                    if (us.`is`(this) && isUpper(us)) level.setBlock(above, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 35)
                }
            }
            return super.playerWillDestroy(level, pos, state, player)
        }

        override fun useWithoutItem(state: BlockState, level: Level, pos: BlockPos, player: Player, hit: BlockHitResult): InteractionResult {
            if (level.isClientSide) return InteractionResult.PASS  // 접속 여부는 서버가 정함 (쓰는 중이면 아무 일 없게)
            val sp = player as? ServerPlayer ?: return InteractionResult.PASS
            val base = if (isUpper(state)) pos.below() else pos
            if (!level.getBlockState(base).`is`(this)) return InteractionResult.PASS
            // 2.1.0-dev8: dev6 이전에 놓은 1칸짜리 — 위가 비어 있으면 위 반쪽을 채움
            if (!isUpper(state) && level.getBlockState(pos.above()).isAir)
                level.setBlock(pos.above(), state.setValue(HALF, net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER), 3)
            return if (enter(sp, base, apertureMm)) InteractionResult.SUCCESS else InteractionResult.PASS
        }
    }
    val HALF: net.minecraft.world.level.block.state.properties.EnumProperty<net.minecraft.world.level.block.state.properties.DoubleBlockHalf> =
        net.minecraft.world.level.block.state.properties.BlockStateProperties.DOUBLE_BLOCK_HALF
    /** 몸이 부딪히는 가운데 기둥 (2.1.0-dev7) */
    private val PIER: VoxelShape = Block.box(5.0, 0.0, 5.0, 11.0, 16.0, 11.0)

    private fun scope(name: String, mm: Int, w: Double, topPx: Double, sound: SoundType): Pair<Block, Item> {
        val bkey = ResourceKey.create(Registries.BLOCK, Cheonsang.id(name))
        val a = 8.0 - w / 2; val b = 8.0 + w / 2
        val block = Registry.register(BuiltInRegistries.BLOCK, bkey,
            // 2.1.0-dev8: 위·아래 어느 쪽을 가리켜도 2블록 상자 하나로 (아래 반쪽은 위로, 위 반쪽은 아래로 뻗음)
            ScopeBlock(mm, net.minecraft.world.phys.shapes.Shapes.box(a / 16, 0.0, a / 16, b / 16, topPx / 16, b / 16),
                net.minecraft.world.phys.shapes.Shapes.box(a / 16, -1.0, a / 16, b / 16, topPx / 16 - 1.0, b / 16),
                BlockBehaviour.Properties.of().setId(bkey).strength(1.5f).sound(sound).noOcclusion()
                    .pushReaction(net.minecraft.world.level.material.PushReaction.IMMOVEABLE)))
        val ikey = ResourceKey.create(Registries.ITEM, Cheonsang.id(name))
        val item = Registry.register(BuiltInRegistries.ITEM, ikey, BlockItem(block, Item.Properties().setId(ikey).useBlockDescriptionPrefix().stacksTo(1)))
        return block to item
    }

    // 2.1.0-dev7: 선택 상자 = 가로 w px, 위 반쪽은 topPx 높이까지 (경통 전체를 다 감싸지는 않음 — 돌기 때문)
    val SCOPE_80 = scope("scope_80", 80, 10.0, 30.0, SoundType.WOOD)
    val SCOPE_127 = scope("scope_127", 127, 12.0, 32.0, SoundType.METAL)
    val SCOPE_200 = scope("scope_200", 200, 14.0, 28.0, SoundType.METAL)
    val SCOPE_305 = scope("scope_305", 305, 16.0, 28.0, SoundType.WOOD)
    val SCOPES = listOf(SCOPE_80, SCOPE_127, SCOPE_200, SCOPE_305)

    /** 2.1.0-dev2: 경통 방향 (yaw·pitch, 도) — 월드에 저장, 바뀌면 주변 클라이언트로 (경통 렌더러가 그대로 돌림) */
    class ScopeEntity(pos: BlockPos, state: BlockState) : net.minecraft.world.level.block.entity.BlockEntity(SCOPE_ENTITY, pos, state) {
        var yaw = 180f
        var pitch = -35f
        override fun loadAdditional(input: net.minecraft.world.level.storage.ValueInput) {
            yaw = input.getFloatOr("yaw", 180f); pitch = input.getFloatOr("pitch", -35f)
        }
        override fun saveAdditional(output: net.minecraft.world.level.storage.ValueOutput) {
            output.putFloat("yaw", yaw); output.putFloat("pitch", pitch)
        }
        override fun getUpdatePacket() = net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket.create(this)
        override fun getUpdateTag(registries: net.minecraft.core.HolderLookup.Provider): net.minecraft.nbt.CompoundTag = saveCustomOnly(registries)
        fun aim(y: Float, p: Float) {
            if (!y.isFinite() || !p.isFinite()) return
            yaw = y; pitch = p.coerceIn(-90f, MAX_DOWN); setChanged()
            level?.sendBlockUpdated(blockPos, blockState, blockState, 3)
        }
    }
    val SCOPE_ENTITY: net.minecraft.world.level.block.entity.BlockEntityType<ScopeEntity> = Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE, Cheonsang.id("scope"),
        net.fabricmc.fabric.api.`object`.builder.v1.block.entity.FabricBlockEntityTypeBuilder.create(::ScopeEntity, SCOPE_80.first, SCOPE_127.first, SCOPE_200.first, SCOPE_305.first).build())

    // ── 패킷 ──
    /** 서버 → 클라이언트: 그 망원경에 접속 (구경, 마지막 방향) */
    data class Enter(val pos: BlockPos, val aperture: Int, val yaw: Float, val pitch: Float) : CustomPacketPayload { override fun type() = ENTER }
    /** 서버 → 클라이언트: 접속 끊김 (망원경이 없어짐·멀어짐) */
    data class Exit(val pos: BlockPos) : CustomPacketPayload { override fun type() = EXIT }
    /** 클라이언트 → 서버: 나옴 (마지막 방향) */
    data class Leave(val pos: BlockPos, val yaw: Float, val pitch: Float) : CustomPacketPayload { override fun type() = LEAVE }
    /** 클라이언트 → 서버: 보는 중 시선 (초당 5번 안팎) → 경통이 따라 돎 */
    data class Aim(val pos: BlockPos, val yaw: Float, val pitch: Float) : CustomPacketPayload { override fun type() = AIM }

    val ENTER = CustomPacketPayload.Type<Enter>(Cheonsang.id("scope_enter"))
    val EXIT = CustomPacketPayload.Type<Exit>(Cheonsang.id("scope_exit"))
    val LEAVE = CustomPacketPayload.Type<Leave>(Cheonsang.id("scope_leave"))
    val AIM = CustomPacketPayload.Type<Aim>(Cheonsang.id("scope_aim"))
    private val AIM_CODEC: StreamCodec<RegistryFriendlyByteBuf, Aim> = StreamCodec.composite(
        BlockPos.STREAM_CODEC, Aim::pos, ByteBufCodecs.FLOAT, Aim::yaw, ByteBufCodecs.FLOAT, Aim::pitch, ::Aim)
    private val aimLimit = RateLimit(40.0, 12.0)
    /** 2.1.0-dev3: 경통이 땅에 박히지 않게 — 지평선 아래 30° 까지 (마크 pitch 는 아래가 +) */
    const val MAX_DOWN = 30f
    private val ENTER_CODEC: StreamCodec<RegistryFriendlyByteBuf, Enter> = StreamCodec.composite(
        BlockPos.STREAM_CODEC, Enter::pos, ByteBufCodecs.VAR_INT, Enter::aperture, ByteBufCodecs.FLOAT, Enter::yaw, ByteBufCodecs.FLOAT, Enter::pitch, ::Enter)
    private val EXIT_CODEC: StreamCodec<RegistryFriendlyByteBuf, Exit> = StreamCodec.composite(BlockPos.STREAM_CODEC, Exit::pos, ::Exit)
    private val LEAVE_CODEC: StreamCodec<RegistryFriendlyByteBuf, Leave> = StreamCodec.composite(
        BlockPos.STREAM_CODEC, Leave::pos, ByteBufCodecs.FLOAT, Leave::yaw, ByteBufCodecs.FLOAT, Leave::pitch, ::Leave)

    // ── 접속 (한 망원경에 한 사람) ──
    private class Use(val level: Level, val pos: BlockPos)
    private val users = HashMap<UUID, Use>()

    private fun enter(p: ServerPlayer, pos: BlockPos, mm: Int): Boolean {
        val level = p.level()
        val other = users.entries.firstOrNull { it.key != p.uuid && it.value.level == level && it.value.pos == pos }
        if (other != null) return false
        if (!ServerPlayNetworking.canSend(p, ENTER)) return false
        users[p.uuid] = Use(level, pos.immutable())
        val be = level.getBlockEntity(pos) as? ScopeEntity
        val yaw = be?.yaw ?: p.yRot
        val pitch = be?.pitch ?: -35f
        ServerPlayNetworking.send(p, Enter(pos, mm, yaw, pitch))
        return true
    }

    private fun release(id: UUID, server: MinecraftServer, notify: Boolean) {
        val u = users.remove(id) ?: return
        if (notify) server.playerList.getPlayer(id)?.let { if (ServerPlayNetworking.canSend(it, EXIT)) ServerPlayNetworking.send(it, Exit(u.pos)) }
    }

    fun register() {
        BINOCULARS; SMALL_OBJECTIVE; SCOPES; SCOPE_ENTITY  // 클래스 로딩 시 등록
        PayloadTypeRegistry.clientboundPlay().register(ENTER, ENTER_CODEC)
        PayloadTypeRegistry.clientboundPlay().register(EXIT, EXIT_CODEC)
        PayloadTypeRegistry.serverboundPlay().register(LEAVE, LEAVE_CODEC)
        PayloadTypeRegistry.serverboundPlay().register(AIM, AIM_CODEC)
        ServerPlayNetworking.registerGlobalReceiver(AIM) { p, ctx ->
            val me = ctx.player()
            val u = users[me.uuid] ?: return@registerGlobalReceiver
            if (u.pos != p.pos || !aimLimit.allow(me.uuid)) return@registerGlobalReceiver
            (u.level.getBlockEntity(u.pos) as? ScopeEntity)?.aim(p.yaw, p.pitch)
        }
        ServerPlayNetworking.registerGlobalReceiver(LEAVE) { p, ctx ->
            val me = ctx.player()
            val u = users[me.uuid] ?: return@registerGlobalReceiver
            if (u.pos != p.pos) return@registerGlobalReceiver
            (u.level.getBlockEntity(u.pos) as? ScopeEntity)?.aim(p.yaw, p.pitch)
            users.remove(me.uuid)
        }
        ServerPlayConnectionEvents.DISCONNECT.register { h, _ -> users.remove(h.player.uuid); aimLimit.forget(h.player.uuid) }
        // 망원경이 없어졌거나 멀어졌거나 다른 차원이면 끊음
        var n = 0
        ServerTickEvents.END_SERVER_TICK.register { server ->
            if (users.isEmpty() || ++n % 10 != 0) return@register
            for (id in users.keys.toList()) {
                val u = users[id] ?: continue
                val p = server.playerList.getPlayer(id)
                val gone = p == null || p.level() != u.level || u.level.getBlockState(u.pos).block !is ScopeBlock ||
                    p.position().distanceToSqr(u.pos.x + 0.5, u.pos.y + 0.5, u.pos.z + 0.5) > 16.0
                if (gone) release(id, server, p != null)
            }
        }
        // 크리에이티브 "도구 및 유틸리티" 탭: 망원경(spyglass) 뒤에 쌍안경·설치 망원경·렌즈
        net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents.modifyOutputEvent(
            ResourceKey.create(Registries.CREATIVE_MODE_TAB, net.minecraft.resources.Identifier.withDefaultNamespace("tools_and_utilities"))
        ).register { out ->
            var after: Item = net.minecraft.world.item.Items.SPYGLASS
            for (it in listOf(BINOCULARS, SCOPE_80.second, SCOPE_127.second, SCOPE_200.second, SCOPE_305.second, SMALL_OBJECTIVE, MEDIUM_OBJECTIVE, MIRROR, LARGE_MIRROR)) {
                out.insertAfter(after, it); after = it
            }
        }
    }
}
