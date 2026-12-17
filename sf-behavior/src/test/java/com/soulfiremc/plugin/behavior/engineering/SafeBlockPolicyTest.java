package com.soulfiremc.plugin.behavior.engineering;

import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SafeBlockPolicyTest {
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
        assertTrue(SafeBlockPolicy.isSafeNaturalObstacle(Blocks.DIRT.defaultBlockState()));
        assertFalse(SafeBlockPolicy.isSafeNaturalObstacle(Blocks.COBBLESTONE.defaultBlockState()));
        assertFalse(SafeBlockPolicy.isSafeNaturalObstacle(Blocks.CHEST.defaultBlockState()));
        assertFalse(SafeBlockPolicy.isSafeNaturalObstacle(Blocks.BEACON.defaultBlockState()));
        assertFalse(SafeBlockPolicy.isSafeNaturalObstacle(Blocks.NETHER_PORTAL.defaultBlockState()));
        assertFalse(SafeBlockPolicy.isSafeNaturalObstacle(Blocks.TNT.defaultBlockState()));
    }
}
