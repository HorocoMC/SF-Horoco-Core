package com.soulfiremc.plugin.behavior.survival;

import com.soulfiremc.plugin.behavior.state.BehaviorState;
import com.soulfiremc.server.bot.BotConnection;
import com.soulfiremc.sfcore.api.CoreAPI;
import com.soulfiremc.sfcore.api.context.BotContext;
import net.minecraft.client.player.LocalPlayer;

/** @deprecated Use {@link OffhandManager}, which manages both the default shield and crisis totems. */
@Deprecated(forRemoval = true)
public final class AutoTotemController {
    private AutoTotemController() {
    }

    /** Compatibility overload; submits the update to the owning Bot's tick queue. */
    @Deprecated(forRemoval = false)
    public static boolean tick(BotConnection bot, BehaviorState state, LocalPlayer player) {
        if (bot == null || state == null) {
            return false;
        }
        return enqueueTick(CoreAPI.getBotContext(bot), state);
    }

    /** Compatibility shim; state and inventory work run on the owning Bot's tick thread. */
    @Deprecated(forRemoval = true)
    public static boolean tick(BotContext context, BehaviorState state, LocalPlayer player) {
        return enqueueTick(context, state);
    }

    private static boolean enqueueTick(BotContext context, BehaviorState state) {
        if (context == null || context.isClosed() || state == null) {
            return false;
        }
        return context.enqueueTask(tickContext -> {
            var minecraft = tickContext.connection().minecraft();
            OffhandManager.tick(tickContext, state, minecraft == null ? null : minecraft.player);
        });
    }

    /** @return the inventory-menu slot used for offhand actions (45). */
    @Deprecated(forRemoval = false)
    public static int offhandMenuSlot() {
        return InventoryClickHelper.OFFHAND_MENU_SLOT;
    }
}
