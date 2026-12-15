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

    /** Compatibility overload for integrations that still pass the raw Bot connection. */
    @Deprecated(forRemoval = false)
    public static boolean tick(BotConnection bot, BehaviorState state, LocalPlayer player) {
        return tick(CoreAPI.getBotContext(bot), state, player);
    }

    /** Compatibility shim for integrations compiled against the original behavior plugin. */
    @Deprecated(forRemoval = true)
    public static boolean tick(BotContext context, BehaviorState state, LocalPlayer player) {
        return OffhandManager.tick(context, state, player);
    }

    /** @return the inventory-menu slot used for offhand actions (45). */
    @Deprecated(forRemoval = false)
    public static int offhandMenuSlot() {
        return InventoryClickHelper.OFFHAND_MENU_SLOT;
    }
}
