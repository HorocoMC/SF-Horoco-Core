package com.soulfiremc.plugin.behavior.controller;

import com.soulfiremc.plugin.behavior.state.BehaviorState;
import com.soulfiremc.sfcore.api.context.BotContext;
import com.soulfiremc.sfcore.api.math.EntityFinder;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Player;

/** Cached same-world player lookup shared by follow, combat, and guard controllers. */
public final class BehaviorTargetFinder {
    private static final int FULL_SCAN_INTERVAL_TICKS = 3;

    private BehaviorTargetFinder() {
    }

    /** Uses a cached UUID every tick and staggers fallback name scans across Bots. */
    public static Player find(BotContext context, BehaviorState state, LocalPlayer self, String targetName) {
        if (context == null || context.isClosed() || state == null || self == null
            || targetName == null || targetName.isBlank()) {
            return null;
        }

        var cached = EntityFinder.findOnlinePlayerByUuid(self, targetName, state.targetPlayerUuid());
        if (cached != null) {
            return cached;
        }

        var scheduler = context.tickScheduler();
        if (!state.shouldLookupTargetByName(scheduler.isStaggeredTick(FULL_SCAN_INTERVAL_TICKS))) {
            return null;
        }
        var target = EntityFinder.findOnlinePlayerOrNull(self, targetName);
        state.setTargetPlayerUuid(target == null ? null : target.getUUID());
        return target;
    }
}
