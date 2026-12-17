package com.soulfiremc.sfcore.api.context;

/** Shared priority bands for short-lived Bot action-resource leases. */
public enum ActionPriority {
    CRITICAL_SURVIVAL(100),
    BRIDGE_CANCEL_HOLD(90),
    ELYTRA_FLIGHT(80),
    EAT_FOOD(60),
    SHIELD_BLOCK(40),
    SWARM_FORMATION(30),
    COMBAT_FOLLOW(20);

    private final int value;

    ActionPriority(int value) {
        this.value = value;
    }

    public int value() {
        return value;
    }
}
