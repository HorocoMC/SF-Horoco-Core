package com.soulfiremc.sfcore.api.math;

import com.soulfiremc.server.bot.BotConnection;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Player;

import java.util.Optional;

/**
 * 在线玩家安全查找工具。
 *
 * <p>防范“视距外 / 未入服”场景下的 NPE 与脏数据：</p>
 * <ul>
 *   <li>{@code self}（假人本地玩家）为 null 时直接返回空；</li>
 *   <li>{@code self.level()} 为 null（假人尚未入服/世界未加载）时直接返回空；</li>
 *   <li>遍历 {@link ClientLevel#players()} 时跳过已被移除（{@code isRemoved()}）
 *       或生命值 {@code <= 0}（已死亡/濒死）的实体，避免后续插件拿到无效目标。</li>
 * </ul>
 *
 * <p>名字匹配不区分大小写。所有方法均为纯查询，无副作用，线程安全
 * （调用方应保证在假人 Tick 线程中调用，以获得一致的世界快照）。</p>
 */
public final class EntityFinder {
    /** 工具类，禁止实例化。 */
    private EntityFinder() {
    }

    /**
     * 在假人当前世界中按名字查找在线玩家。
     *
     * @param self 本地玩家（假人自身），可为 null
     * @param name 玩家名（不区分大小写），可为 null
     * @return 命中的在线玩家；未找到、参数非法或世界未就绪时返回 {@link Optional#empty()}
     */
    public static Optional<Player> findOnlinePlayer(LocalPlayer self, String name) {
        // 防御性校验：自身或名字非法直接返回空，绝不抛 NPE。
        if (self == null || name == null || name.isBlank()) {
            return Optional.empty();
        }

        // 假人未入服时 level() 为 null，必须先判空。
        var level = self.level();
        if (level == null) {
            return Optional.empty();
        }

        // Entity.level() 的声明类型是 Level，只有 ClientLevel 才有 players()。
        // 本地玩家恒处于 ClientLevel 中，instanceof 校验同时起到类型收窄作用。
        if (!(level instanceof ClientLevel clientLevel)) {
            return Optional.empty();
        }

        var players = clientLevel.players();
        if (players == null || players.isEmpty()) {
            return Optional.empty();
        }

        for (var player : players) {
            // 列表可能在遍历中被并发修改或混入 null 元素，逐个防御。
            if (player == null) {
                continue;
            }
            // 跳过已移除的实体（离开视距/卸载）。
            if (player.isRemoved()) {
                continue;
            }
            // 跳过已死亡或生命值耗尽的玩家（Player 继承自 LivingEntity）。
            if (player.getHealth() <= 0.0F) {
                continue;
            }
            var playerName = player.getName();
            if (playerName == null) {
                continue;
            }
            if (playerName.getString().equalsIgnoreCase(name)) {
                return Optional.of(player);
            }
        }
        return Optional.empty();
    }

    /**
     * 便捷重载：直接从假人连接解析本地玩家后查找。
     * 内部对 {@code bot}、{@code bot.minecraft()}、{@code player} 均做 null 防御。
     *
     * @param bot  假人连接，可为 null
     * @param name 玩家名（不区分大小写），可为 null
     * @return 命中的在线玩家；未找到或假人未就绪时返回 {@link Optional#empty()}
     */
    public static Optional<Player> findOnlinePlayer(BotConnection bot, String name) {
        if (bot == null) {
            return Optional.empty();
        }
        var minecraft = bot.minecraft();
        if (minecraft == null) {
            return Optional.empty();
        }
        // minecraft.player 在假人连接/入服前为 null，findOnlinePlayer(LocalPlayer, String)
        // 内部已处理 null，这里直接透传即可。
        return findOnlinePlayer(minecraft.player, name);
    }
}
