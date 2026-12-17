package com.soulfiremc.plugin.behavior.engineering;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;

/** Small, explicit allowlists shared by the opt-in construction and obstacle-clearing helpers. */
final class SafeBlockPolicy {
    private SafeBlockPolicy() {
    }

    static boolean isSafeBuildingStack(ItemStack stack) {
        if (stack == null || stack.isEmpty() || !(stack.getItem() instanceof BlockItem blockItem)) {
            return false;
        }
        var block = blockItem.getBlock();
        return isSafeBuildingBlock(block);
    }

    static boolean isSafeBuildingBlock(Block block) {
        if (block == null || block instanceof FallingBlock) {
            return false;
        }
        var defaultState = block.defaultBlockState();
        if (defaultState.hasBlockEntity()) {
            return false;
        }
        return defaultState.is(BlockTags.DIRT)
            || defaultState.is(BlockTags.PLANKS)
            || defaultState.is(Blocks.STONE)
            || defaultState.is(Blocks.COBBLESTONE)
            || defaultState.is(Blocks.COBBLED_DEEPSLATE)
            || defaultState.is(Blocks.DEEPSLATE)
            || defaultState.is(Blocks.NETHERRACK)
            || defaultState.is(Blocks.BLACKSTONE)
            || defaultState.is(Blocks.BASALT);
    }

    /**
     * Only common natural materials are eligible for clearing. No block entity, fluid, gravity
     * block, utility block, or portal is ever mined by this policy.
     */
    static boolean isSafeNaturalObstacle(BlockState state) {
        if (state == null || state.isAir() || state.hasBlockEntity() || !state.getFluidState().isEmpty()) {
            return false;
        }
        var block = state.getBlock();
        return !(block instanceof FallingBlock)
            && (state.is(BlockTags.DIRT)
                || state.is(BlockTags.LEAVES)
                || state.is(Blocks.STONE)
                || state.is(Blocks.DEEPSLATE)
                || state.is(Blocks.GRANITE)
                || state.is(Blocks.DIORITE)
                || state.is(Blocks.ANDESITE)
                || state.is(Blocks.TUFF)
                || state.is(Blocks.CALCITE)
                || state.is(Blocks.DRIPSTONE_BLOCK)
                || state.is(Blocks.NETHERRACK)
                || state.is(Blocks.BASALT)
                || state.is(Blocks.MUD)
                || state.is(Blocks.MOSS_BLOCK));
    }

    static boolean hasSolidCollision(BlockState state, BlockGetter level, BlockPos pos) {
        return state != null && state.getFluidState().isEmpty()
            && !state.getCollisionShape(level, pos).isEmpty();
    }
}
