package com.soulfiremc.plugin.behavior.survival;

import net.minecraft.world.item.ItemStack;

/** Shared durability gates for defensive equipment and tools used by behavior automation. */
public final class EquipmentDurability {
    public static final int MIN_SHIELD_REMAINING_DURABILITY = 24;
    public static final int MIN_TOOL_REMAINING_DURABILITY = 10;

    private EquipmentDurability() {
    }

    /** Returns zero for empty or non-damageable stacks; callers that allow those stacks should use {@link #meetsMinimum}. */
    public static int remainingDurability(ItemStack stack) {
        if (stack == null || stack.isEmpty() || !stack.isDamageableItem()) {
            return 0;
        }
        return Math.max(0, stack.getMaxDamage() - stack.getDamageValue());
    }

    /**
     * Accepts a non-damageable item because it cannot break, but rejects damageable stacks below
     * the requested remaining-durability floor.
     */
    public static boolean meetsMinimum(ItemStack stack, int minimumRemainingDurability) {
        if (stack == null || stack.isEmpty() || minimumRemainingDurability < 0) {
            return false;
        }
        return !stack.isDamageableItem() || remainingDurability(stack) >= minimumRemainingDurability;
    }
}
