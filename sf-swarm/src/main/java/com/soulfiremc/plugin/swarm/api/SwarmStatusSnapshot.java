package com.soulfiremc.plugin.swarm.api;

import com.soulfiremc.plugin.swarm.state.FormationShape;
import com.soulfiremc.plugin.swarm.state.SwarmRole;

import java.util.List;
import java.util.Objects;

/** Immutable, point-in-time view of swarm configuration and per-Bot coordinates. */
public record SwarmStatusSnapshot(
    boolean active,
    String commanderName,
    FormationShape formationShape,
    int requestedGeneralCount,
    int assignedBotCount,
    int generalCount,
    int soldierCount,
    long revision,
    boolean commanderPositionKnown,
    String commanderDimension,
    double commanderX,
    double commanderY,
    double commanderZ,
    List<MemberSnapshot> members
) {
    public SwarmStatusSnapshot {
        commanderName = Objects.requireNonNullElse(commanderName, "");
        commanderDimension = Objects.requireNonNullElse(commanderDimension, "");
        formationShape = Objects.requireNonNull(formationShape, "formationShape must not be null");
        members = List.copyOf(Objects.requireNonNull(members, "members must not be null"));
    }

    /** Immutable member role/slot/position information, safe to send to UI or AI consumers. */
    public record MemberSnapshot(
        String botName,
        String generalName,
        SwarmRole role,
        int slotIndex,
        int generalSlotIndex,
        boolean positionKnown,
        String dimension,
        double x,
        double y,
        double z
    ) {
        public MemberSnapshot {
            Objects.requireNonNull(botName, "botName must not be null");
            Objects.requireNonNull(role, "role must not be null");
            dimension = Objects.requireNonNullElse(dimension, "");
        }
    }
}
