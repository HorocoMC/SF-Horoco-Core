package com.soulfiremc.sfcore.api.math;

import com.soulfiremc.server.bot.BotConnection;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 针对 SoulFire Bot 当前 ClientLevel 的严格在线玩家查找器。
 *
 * <p>目标玩家只有同时满足以下条件才会返回：非 null、与本地玩家在同一个 Level 实例、
 * 未被移除、处于存活状态且生命值大于 0、不是旁观者，并且名称匹配。</p>
 *
 * <p><strong>Thread-safety：</strong>参数/连接的 null 与断线状态会安全处理，但 Minecraft 实体和
 * 世界集合不是线程安全的。本 API 应在对应 Bot 的游戏/Tick 线程调用。高频调用请使用
 * {@link #findOnlinePlayerOrNull(LocalPlayer, String)}，避免成功结果包装成 Optional。</p>
 */
public final class EntityFinder {
    private EntityFinder() {
    }

    /**
     * 按玩家名（忽略大小写）查找严格有效的在线玩家，返回 Optional 形式。
     *
     * @param self Bot 的本地玩家，可为 null
     * @param name 玩家名，可为 null 或空白
     * @return 有效且名称匹配的玩家；否则为空
     */
    public static Optional<Player> findOnlinePlayer(LocalPlayer self, String name) {
        return Optional.ofNullable(findOnlinePlayerOrNull(self, name));
    }

    /**
     * 按缓存 UUID 在当前 ClientLevel 中执行 O(1) 查找，不创建 Optional 或遍历玩家列表。
     *
     * <p>即使 UUID 命中，仍重新检查名称、世界、移除、生命值和旁观者状态；UUID 缓存不能绕过
     * 在线实体有效性验证。</p>
     */
    public static Player findOnlinePlayerByUuid(LocalPlayer self, String name, UUID playerUuid) {
        if (self == null || name == null || name.isBlank() || playerUuid == null
            || !(self.level() instanceof ClientLevel clientLevel)) {
            return null;
        }
        var target = clientLevel.getPlayerByUUID(playerUuid);
        return isValidPlayer(target, self.level(), name) ? target : null;
    }

    /**
     * 按玩家名（忽略大小写）查找严格有效的在线玩家，不创建 Optional 包装。
     *
     * <p>有效条件全部同时满足：玩家非 null、与自身位于同一个 Level 实例、未移除、
     * {@code isAlive()} 为 true、{@code getHealth() > 0} 且 {@code isSpectator()} 为 false。</p>
     *
     * <p>遍历使用索引而非 iterator，以避免查找成功/失败时创建迭代器；但这并不使 Minecraft
     * 的玩家列表线程安全，调用方仍须在该 Bot 所属游戏线程调用。</p>
     *
     * @param self Bot 的本地玩家，可为 null
     * @param name 玩家名，可为 null 或空白
     * @return 命中的玩家；未找到或上下文尚未就绪时返回 null
     */
    public static Player findOnlinePlayerOrNull(LocalPlayer self, String name) {
        if (self == null || name == null || name.isBlank()) {
            return null;
        }

        var selfLevel = self.level();
        if (!(selfLevel instanceof ClientLevel clientLevel)) {
            return null;
        }

        var players = clientLevel.players();
        if (players == null || players.isEmpty()) {
            return null;
        }
        return findInPlayers(players, selfLevel, name);
    }

    /**
     * 从 BotConnection 取得本地玩家后查找，返回 Optional 形式。
     *
     * @param bot Bot 连接，可为 null
     * @param name 玩家名，可为 null 或空白
     * @return 严格有效的匹配玩家；否则为空
     */
    public static Optional<Player> findOnlinePlayer(BotConnection bot, String name) {
        return Optional.ofNullable(findOnlinePlayerOrNull(bot, name));
    }

    /**
     * 零 Optional 分配的 BotConnection 查找重载。
     *
     * @param bot Bot 连接，可为 null 或正在断线
     * @param name 玩家名，可为 null 或空白
     * @return 严格有效的匹配玩家；未连接/断线/未找到时返回 null
     */
    public static Player findOnlinePlayerOrNull(BotConnection bot, String name) {
        if (bot == null || bot.isDisconnecting() || name == null || name.isBlank()) {
            return null;
        }
        var minecraft = bot.minecraft();
        if (minecraft == null || minecraft.player == null) {
            return null;
        }
        return findOnlinePlayerOrNull(minecraft.player, name);
    }

    /**
     * 遍历世界玩家集合并执行所有有效性与名称校验。
     *
     * @param players ClientLevel 提供的在线玩家列表
     * @param expectedLevel 自身所在 Level 实例
     * @param requestedName 要匹配的名称
     * @return 命中玩家或 null
     */
    private static Player findInPlayers(List<? extends Player> players, Level expectedLevel, String requestedName) {
        var count = players.size();
        for (var index = 0; index < count; index++) {
            final Player target;
            try {
                target = players.get(index);
            } catch (IndexOutOfBoundsException concurrentWorldUpdate) {
                // 若原生列表在遍历期间被缩短，返回当前已可见范围内的安全结果。
                break;
            }
            if (isValidPlayer(target, expectedLevel, requestedName)) {
                return target;
            }
        }
        return null;
    }

    private static boolean isValidPlayer(Player target, Level expectedLevel, String requestedName) {
        if (target == null || target.level() != expectedLevel
            || target.isRemoved() || !target.isAlive() || target.getHealth() <= 0.0F || target.isSpectator()) {
            return false;
        }
        var displayName = target.getName();
        if (displayName == null) {
            return false;
        }
        var plainName = displayName.getString();
        return plainName != null && plainName.equalsIgnoreCase(requestedName);
    }
}
