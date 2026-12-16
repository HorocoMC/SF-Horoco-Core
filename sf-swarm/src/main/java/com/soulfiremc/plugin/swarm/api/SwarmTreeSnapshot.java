package com.soulfiremc.plugin.swarm.api;

import com.soulfiremc.plugin.swarm.state.FormationShape;

import java.util.List;
import java.util.Objects;

/** Immutable, point-in-time representation of the compiled N-tier swarm tree and its layout. */
public record SwarmTreeSnapshot(
    boolean active,
    String commanderName,
    NodeSnapshot commanderNode,
    FormationShape formationShape,
    long configurationRevision,
    long treeGeneration,
    long onlineRosterFingerprint,
    double subtreeWidth,
    boolean commanderPositionKnown,
    String commanderWorldKey,
    double commanderX,
    double commanderY,
    double commanderZ,
    List<TierSnapshot> tiers,
    List<NodeSnapshot> members,
    List<String> validationWarnings
) {
    public SwarmTreeSnapshot {
        commanderName = Objects.requireNonNullElse(commanderName, "");
        commanderNode = Objects.requireNonNull(commanderNode, "commanderNode must not be null");
        commanderWorldKey = Objects.requireNonNullElse(commanderWorldKey, "");
        formationShape = Objects.requireNonNull(formationShape, "formationShape must not be null");
        tiers = List.copyOf(Objects.requireNonNull(tiers, "tiers must not be null"));
        members = List.copyOf(Objects.requireNonNull(members, "members must not be null"));
        validationWarnings = List.copyOf(Objects.requireNonNull(validationWarnings, "validationWarnings must not be null"));
        if (!Double.isFinite(subtreeWidth) || !Double.isFinite(commanderX)
            || !Double.isFinite(commanderY) || !Double.isFinite(commanderZ)) {
            throw new IllegalArgumentException("tree snapshot coordinates and dimensions must be finite");
        }
    }

    /** Immutable configured tier and its stable online roster order. */
    public record TierSnapshot(int tier, String title, int configuredTargetSize, int onlineMemberCount,
                               List<String> memberNames) {
        public TierSnapshot {
            Objects.requireNonNull(title, "title must not be null");
            memberNames = List.copyOf(Objects.requireNonNull(memberNames, "memberNames must not be null"));
        }
    }

    /** Immutable tree node including its parent edge, cached formation offset, and last safe location. */
    public record NodeSnapshot(
        String botName,
        String parentName,
        int tier,
        String title,
        int siblingIndex,
        int siblingCount,
        int childCount,
        double offsetRight,
        double offsetBack,
        double subtreeWidth,
        double subtreeDepth,
        boolean positionKnown,
        String worldKey,
        double x,
        double y,
        double z
    ) {
        public NodeSnapshot {
            Objects.requireNonNull(botName, "botName must not be null");
            Objects.requireNonNull(parentName, "parentName must not be null");
            Objects.requireNonNull(title, "title must not be null");
            worldKey = Objects.requireNonNullElse(worldKey, "");
            if (tier < 0 || siblingIndex < 0 || siblingCount < 1 || siblingIndex >= siblingCount
                || childCount < 0 || !Double.isFinite(offsetRight) || !Double.isFinite(offsetBack)
                || !Double.isFinite(subtreeWidth) || !Double.isFinite(subtreeDepth)
                || !Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
                throw new IllegalArgumentException("invalid immutable tree node snapshot");
            }
        }
    }
}
