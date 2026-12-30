package org.zexnocs.folia.storage;

import ca.spottedleaf.moonrise.common.util.TickThread;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.StringTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.CompoundContainer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.Hopper;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import org.bukkit.craftbukkit.CraftWorld;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 仅替代区域和实体来源。使用真实单箱和漏斗、原生槽表和 #31 已转换的转移入口，核对源与目标实存。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.14.0
 */
@Isolated
final class FoliaContainerGuardTest {
    private static MethodHandle deposit;
    private static MethodHandle transfer;
    private static MethodHandle pull;
    private final UUID token = UUID.randomUUID();
    private final ServerLevel level = mock(ServerLevel.class);
    private final BlockPos pos = new BlockPos(1, 65, 3);
    private final ChestBlockEntity chest = new ChestBlockEntity(pos, Blocks.CHEST.defaultBlockState());

    /** 只定义被测的两个原版类型，其余参数类型与 Gradle 工作器中的原生类型共享。 */
    @BeforeAll
    static void loadNativeTransfers() throws Throwable {
        assertNotNull(FoliaTestRegistries.REGISTRIES);
        String copper = "net.minecraft.world.entity.ai.behavior.TransportItemsBetweenContainers";
        String hopper = "net.minecraft.world.level.block.entity.HopperBlockEntity";
        var bytes = FoliaTestWeaver.transform(Map.of(copper, "FoliaCopperGolemMixin", hopper, "FoliaHopperMixin"));
        var loader = new ClassLoader(FoliaContainerGuardTest.class.getClassLoader()) {
            MethodHandles.Lookup define(String name) throws IllegalAccessException {
                var code = bytes.get(name);
                var type = defineClass(name, code, 0, code.length);
                return MethodHandles.privateLookupIn(type, MethodHandles.lookup());
            }
        };
        var ai = loader.define(copper);
        deposit = ai.findStatic(ai.lookupClass(), "addItemsToContainer",
                MethodType.methodType(ItemStack.class, PathfinderMob.class, Container.class));
        var automation = loader.define(hopper);
        transfer = automation.findStatic(automation.lookupClass(), "addItem",
                MethodType.methodType(ItemStack.class, Container.class, Container.class, ItemStack.class, Direction.class));
        pull = automation.findStatic(automation.lookupClass(), "tryTakeInItemFromSlot",
                MethodType.methodType(boolean.class, Hopper.class, Container.class, int.class, Direction.class, Level.class));
    }

    /** 给原版容器写入真实持久封签，使用与引导相同的准入入口。 */
    private FoliaContainerGuard acquire(RandomizableContainerBlockEntity box, String type) {
        var address = new FoliaStorageAddress(UUID.randomUUID(), "minecraft:overworld", 0, 0,
                "world/dimensions/minecraft/overworld/region/r.0.0.mca");
        var point = new FoliaStorageAddress.Point(address, pos.getX(), pos.getY(), pos.getZ(), type,
                "teaneko:seal", UUID.randomUUID().toString(), "teaneko:receipt");
        var world = mock(CraftWorld.class);
        when(world.getUID()).thenReturn(address.id());
        when(level.getWorld()).thenReturn(world);
        when(level.getChunkIfLoaded(0, 0)).thenReturn(mock(LevelChunk.class));
        when(level.getBlockState(pos)).thenReturn(box.getBlockState());
        when(level.getBlockEntity(pos)).thenReturn(box);
        box.setLevel(level);
        box.persistentDataContainer.put(point.sealKey(), StringTag.valueOf(point.seal()));
        var guard = FoliaContainerGuard.acquire(level, point, token);
        assertNotNull(guard);
        assertNull(FoliaContainerGuard.acquire(level, point, UUID.randomUUID()));
        return guard;
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 61})
    void copperGolemKeepsItsRealHandUntilBothEmptyAndMergeSlotsCanAccept(int initial) throws Throwable {
        var carrier = mock(PathfinderMob.class);
        var hand = new ItemStack(Items.WHEAT, 7);
        when(carrier.getMainHandItem()).thenReturn(hand);
        chest.getContents().set(0, initial == 0 ? ItemStack.EMPTY : new ItemStack(Items.WHEAT, initial));
        try (var ignored = mockStatic(TickThread.class)) {
            var guard = acquire(chest, "minecraft:chest");
            try {
                var remaining = (ItemStack) deposit.invoke(carrier, chest);
                assertSame(hand, remaining);
                assertEquals(7, hand.getCount());
                assertEquals(initial, chest.getItem(0).getCount());
                assertTrue(chest.getItem(1).isEmpty());
            } finally {
                guard.release(level, token);
            }
            var remaining = (ItemStack) deposit.invoke(carrier, chest);
            assertTrue(remaining.isEmpty());
            assertEquals(initial + 7, chest.getItem(0).getCount() + chest.getItem(1).getCount());
        }
    }

    @Test
    void hopperAndMinecartCannotMoveEitherSideOrUseACombinedView() throws Throwable {
        var loose = new SimpleContainer(27);
        var incoming = new ItemStack(Items.WHEAT, 5);
        var combined = new CompoundContainer(loose, chest);
        var receiver = mock(Hopper.class);
        chest.getContents().set(0, new ItemStack(Items.WHEAT, 12));
        try (var ignored = mockStatic(TickThread.class)) {
            var guard = acquire(chest, "minecraft:chest");
            try {
                assertSame(incoming, (ItemStack) transfer.invoke(loose, chest, incoming, Direction.UP));
                assertSame(incoming, (ItemStack) transfer.invoke(chest, loose, incoming, Direction.UP));
                assertSame(incoming, (ItemStack) transfer.invoke(loose, combined, incoming, Direction.UP));
                assertFalse((boolean) pull.invoke(receiver, chest, 0, Direction.DOWN, level));
                verifyNoInteractions(receiver);
                assertEquals(5, incoming.getCount());
                assertEquals(12, chest.getItem(0).getCount());
                assertTrue(loose.isEmpty());
            } finally {
                guard.release(level, token);
            }
        }
    }

    /** 原漏斗在途期间既不能自行拉货，也不能被其他原版容器转移，只有本票能取走指定原弓。 */
    @Test
    void hopperKeepsItsOriginalBowUntilTheAuthorizedSlotWrite() throws Throwable {
        var hopper = new HopperBlockEntity(pos, Blocks.HOPPER.defaultBlockState());
        var bow = new ItemStack(Items.BOW);
        hopper.getContents().set(4, bow);
        var source = new SimpleContainer(new ItemStack(Items.WHEAT));
        try (var ignored = mockStatic(TickThread.class)) {
            var guard = acquire(hopper, "minecraft:hopper");
            try {
                assertFalse((boolean) pull.invoke(hopper, source, 0, Direction.DOWN, level));
                assertSame(bow, (ItemStack) transfer.invoke(hopper, source, bow, Direction.UP));
                assertSame(bow, hopper.getItem(4));
                assertTrue(guard.mutate(level, token, new int[]{4}, () ->
                        FoliaContainerGuard.setSlot(hopper, 4, null)));
                assertTrue(hopper.getItem(4).isEmpty());
                assertEquals(1, source.getItem(0).getCount());
            } finally {
                guard.release(level, token);
            }
        }
    }

    @Test
    void queuedDestructionTakesPriorityOverHopperPower() {
        var open = Blocks.HOPPER.defaultBlockState();
        try (var ignored = mockStatic(TickThread.class)) {
            var guard = acquire(new HopperBlockEntity(pos, open), "minecraft:hopper");
            assertTrue(FoliaContainerGuard.blockChange(level, pos, open.cycle(HopperBlock.ENABLED), 2, 512));
            assertTrue(FoliaContainerGuard.deferDestroy(level, pos, true, null, 3));
            guard.release(level, token);
            verify(level).destroyBlock(pos, true, null, 3);
            verify(level, never()).hasNeighborSignal(pos);
        }
    }

    /** 归票时重走 #31 的原版邻居更新，已经切回原信号时不写过期状态。 */
    @ParameterizedTest
    @CsvSource({"true,true", "false,false", "true,false", "false,true"})
    void hopperRechecksLivePowerAfterRelease(boolean enabled, boolean powered) {
        var initial = Blocks.HOPPER.defaultBlockState().setValue(HopperBlock.ENABLED, enabled);
        var changed = initial.cycle(HopperBlock.ENABLED);
        try (var ignored = mockStatic(TickThread.class)) {
            var guard = acquire(new HopperBlockEntity(pos, initial), "minecraft:hopper");
            assertTrue(FoliaContainerGuard.blockChange(level, pos, changed, 2, 512));
            assertTrue(FoliaContainerGuard.blockChange(level, pos, changed, 2, 512));
            when(level.hasNeighborSignal(pos)).thenReturn(powered);
            verify(level, never()).setBlock(pos, changed, 2);
            guard.release(level, token);
            verify(level).hasNeighborSignal(pos);
            verify(level, enabled == powered ? org.mockito.Mockito.times(1) : never()).setBlock(pos, changed, 2);
        }
    }

    @Test
    void destructionBeforeClaimRefusesMutationAndResumesOnlyForTheOriginalTicket() {
        try (var ignored = mockStatic(TickThread.class)) {
            var guard = acquire(chest, "minecraft:chest");
            assertTrue(FoliaContainerGuard.deferDestroy(level, pos, true, null, 3));
            assertTrue(FoliaContainerGuard.deferDestroy(level, pos, false, null, 7));
            assertFalse(guard.mutate(level, token, new int[]{0}, () -> {
                throw new AssertionError("销毁后的目标不应再认领。");
            }));
            guard.release(level, UUID.randomUUID());
            assertTrue(FoliaContainerGuard.held(chest));
            verify(level, never()).destroyBlock(pos, true, null, 3);
            guard.release(level, token);
            guard.release(level, token);
            assertFalse(FoliaContainerGuard.held(chest));
            verify(level).destroyBlock(pos, true, null, 3);
            verify(level, never()).destroyBlock(pos, false, null, 7);
        }
    }
}
