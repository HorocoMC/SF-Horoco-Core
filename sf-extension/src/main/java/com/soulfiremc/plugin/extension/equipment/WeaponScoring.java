package com.soulfiremc.plugin.extension.equipment;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;

/** Hotbar weapon ranking based on 26.3 item attribute modifiers. */
public final class WeaponScoring {
    private static final double BROKEN_DURABILITY_FACTOR = 0.1D;
    private static final int MIN_REMAINING_DURABILITY = 5;

    private WeaponScoring() {
    }

    /** Returns the main-hand attack damage this stack would contribute, or zero for non-weapons. */
    public static double score(ItemStack stack, LocalPlayer player) {
        if (stack == null || stack.isEmpty()) {
            return 0.0D;
        }
        var modifiers = stack.get(DataComponents.ATTRIBUTE_MODIFIERS);
        if (modifiers == null) {
            return 0.0D;
        }
        var baseDamage = player == null ? 1.0D : player.getAttributeBaseValue(Attributes.ATTACK_DAMAGE);
        var damage = modifiers.compute(Attributes.ATTACK_DAMAGE, baseDamage, EquipmentSlot.MAINHAND);
        if (!Double.isFinite(damage) || damage <= 0.0D) {
            return 0.0D;
        }
        if (stack.getMaxDamage() > 0
            && stack.getMaxDamage() - stack.getDamageValue() <= MIN_REMAINING_DURABILITY) {
            return damage * BROKEN_DURABILITY_FACTOR;
        }
        return damage;
    }
}