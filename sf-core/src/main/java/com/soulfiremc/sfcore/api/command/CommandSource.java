package com.soulfiremc.sfcore.api.command;

/** Origin of a command invocation, used by {@link ISubCommand#canExecute(CommandSource)}. */
public enum CommandSource {
    /** Trusted command entered through the SoulFire client console. */
    CLIENT_CONSOLE,
    /** Text received from an in-game chat message. */
    IN_GAME_CHAT,
    /** Trusted invocation created by another internal subsystem. */
    SYSTEM_INTERNAL
}
