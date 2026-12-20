package com.soulfiremc.plugin.extension.equipment;

import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;

/** Armor ranking from 26.3 attribute modifiers, with a durability guard. */
public final class ArmorScoring {
    private static final double ARMOR_WEIGHT = 100.0D;
    private static final double TOUGHNESS_WEIGHT = 50.0D;
    private static final double DURABILITY_WEIGHT = 0.01D;
    private static final double DURABILITY_TIE_BREAKER_CAP = 100.0D;
    private static final int MIN_REMAINING_DURABILITY = 5;

    private ArmorScoring() {
    }

    /** Returns the equipment slot this stack can be worn in, or null for non-equippable items. */
    public static EquipmentSlot equippableSlot(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        var equippable = stack.get(DataComponents.EQUIPPABLE);
        return equippable == null ? null : equippable.slot();
    }

    /** Higher is better; about-to-break pieces score zero so they are never equipped. */
    public static double score(ItemStack stack, EquipmentSlot slot) {
        if (stack == null || stack.isEmpty() || slot == null) {
            return 0.0D;
        }
        var modifiers = stack.get(DataComponents.ATTRIBUTE_MODIFIERS);
        if (modifiers == null) {
            return 0.0D;
        }
        var maxDamage = stack.getMaxDamage();
        var remaining = maxDamage > 0 ? maxDamage - stack.getDamageValue() : 0;
        if (maxDamage > 0 && remaining <= MIN_REMAINING_DURABILITY) {
            return 0.0D;
        }
        var armor = modifiers.compute(Attributes.ARMOR, 0.0D, slot);
        var toughness = modifiers.compute(Attributes.ARMOR_TOUGHNESS, 0.0D, slot);
        return armor * ARMOR_WEIGHT + toughness * TOUGHNESS_WEIGHT
            + Math.min(remaining, DURABILITY_TIE_BREAKER_CAP) * DURABILITY_WEIGHT;
    }
}