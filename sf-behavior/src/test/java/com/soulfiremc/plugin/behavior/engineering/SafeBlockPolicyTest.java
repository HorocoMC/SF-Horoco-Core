package com.soulfiremc.plugin.behavior.engineering;

import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.tags.TagKey;
import net.minecraft.tags.TagLoader;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SafeBlockPolicyTest {
    @BeforeAll
    static void bootstrapMinecraftRegistries() {
        SharedConstants.tryDetectVersion();
        SharedConstants.CHECK_DATA_FIXER_SCHEMA = false;
        Bootstrap.bootStrap();
        for (var registry : BuiltInRegistries.REGISTRY) {
            bindTagsToEmpty(registry);
        }
    }

    @Test
    void buildingAllowlistRejectsGravityExplosiveAndFunctionalBlocks() {
        assertTrue(SafeBlockPolicy.isSafeBuildingBlock(Blocks.STONE));
        assertTrue(SafeBlockPolicy.isSafeBuildingBlock(Blocks.COBBLESTONE));
        assertFalse(SafeBlockPolicy.isSafeBuildingBlock(Blocks.GRAVEL));
        assertFalse(SafeBlockPolicy.isSafeBuildingBlock(Blocks.TNT));
        assertFalse(SafeBlockPolicy.isSafeBuildingBlock(Blocks.CHEST));
        assertFalse(SafeBlockPolicy.isSafeBuildingBlock(Blocks.FURNACE));
    }

    @Test
    void obstacleClearListRejectsCommonStructureAndFunctionalBlocks() {
        assertTrue(SafeBlockPolicy.isSafeNaturalObstacle(Blocks.STONE.defaultBlockState()));
        assertTrue(SafeBlockPolicy.isSafeNaturalObstacle(Blocks.GRANITE.defaultBlockState()));
        assertFalse(SafeBlockPolicy.isSafeNaturalObstacle(Blocks.COBBLESTONE.defaultBlockState()));
        assertFalse(SafeBlockPolicy.isSafeNaturalObstacle(Blocks.CHEST.defaultBlockState()));
        assertFalse(SafeBlockPolicy.isSafeNaturalObstacle(Blocks.BEACON.defaultBlockState()));
        assertFalse(SafeBlockPolicy.isSafeNaturalObstacle(Blocks.NETHER_PORTAL.defaultBlockState()));
        assertFalse(SafeBlockPolicy.isSafeNaturalObstacle(Blocks.TNT.defaultBlockState()));
    }

    private static <T> void bindTagsToEmpty(Registry<T> registry) {
        try {
            registry.prepareTagReload(
                new TagLoader.LoadResult<T>(registry.key(), Map.<TagKey<T>, List<Holder<T>>>of())
            ).apply();
        } catch (IllegalStateException failure) {
            if (registry instanceof MappedRegistry<?> mappedRegistry
                && Objects.equals(failure.getMessage(), "Invalid method used for tag loading")) {
                mappedRegistry.bindAllTagsToEmpty();
                mappedRegistry.freeze();
                return;
            }
            throw failure;
        }
    }
}
