package com.soulfiremc.plugin.swarm.formation;

import com.soulfiremc.plugin.swarm.state.SwarmRole;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Deterministic, bounded general/soldier allocation with automatic general-loss failover. */
public final class SwarmRosterAllocator {
    public static final int MAX_GENERALS = 32;

    private SwarmRosterAllocator() {
    }

    /**
     * Allocates the first {@code requestedGeneralCount} sorted, unique Bot names as generals and
     * distributes all remaining Bots round-robin. Re-running after a disconnect promotes the next
     * deterministic member and immediately rebuilds every soldier's general assignment.
     *
     * @return immutable map keyed by normalized, case-insensitive account name
     */
    public static Map<String, Assignment> allocate(Collection<String> botNames, int requestedGeneralCount) {
        Objects.requireNonNull(botNames, "botNames must not be null");
        if (requestedGeneralCount < 1 || requestedGeneralCount > MAX_GENERALS) {
            throw new IllegalArgumentException("general count must be between 1 and " + MAX_GENERALS);
        }

        var uniqueByKey = new HashMap<String, NamedBot>(botNames.size());
        for (var botName : botNames) {
            if (botName == null || botName.isBlank()) {
                continue;
            }
            var displayName = botName.strip();
            var normalizedName = normalize(displayName);
            var candidate = new NamedBot(displayName, normalizedName);
            var previous = uniqueByKey.get(normalizedName);
            if (previous == null || displayName.compareTo(previous.displayName()) < 0) {
                uniqueByKey.put(normalizedName, candidate);
            }
        }
        var ordered = new ArrayList<>(uniqueByKey.values());
        ordered.sort((left, right) -> {
            var normalizedComparison = left.normalizedName().compareTo(right.normalizedName());
            return normalizedComparison != 0
                ? normalizedComparison
                : left.displayName().compareTo(right.displayName());
        });
        if (ordered.isEmpty()) {
            return Map.of();
        }

        var generalCount = Math.min(requestedGeneralCount, ordered.size());
        var soldierCount = ordered.size() - generalCount;
        var soldiersPerGeneral = new int[generalCount];
        for (var index = 0; index < soldierCount; index++) {
            soldiersPerGeneral[index % generalCount]++;
        }

        var assignments = new LinkedHashMap<String, Assignment>(ordered.size());
        for (var generalIndex = 0; generalIndex < generalCount; generalIndex++) {
            var general = ordered.get(generalIndex);
            assignments.put(general.normalizedName(), new Assignment(
                general.displayName(),
                SwarmRole.GENERAL,
                general.displayName(),
                generalIndex,
                -1,
                generalCount,
                soldiersPerGeneral[generalIndex]));
        }

        var nextSlotByGeneral = new int[generalCount];
        for (var memberIndex = generalCount; memberIndex < ordered.size(); memberIndex++) {
            var soldierIndex = memberIndex - generalCount;
            var generalIndex = soldierIndex % generalCount;
            var general = ordered.get(generalIndex);
            var soldier = ordered.get(memberIndex);
            assignments.put(soldier.normalizedName(), new Assignment(
                soldier.displayName(),
                SwarmRole.SOLDIER,
                general.displayName(),
                generalIndex,
                nextSlotByGeneral[generalIndex]++,
                generalCount,
                soldiersPerGeneral[generalIndex]));
        }
        return Map.copyOf(assignments);
    }

    /** Locale-independent key used by the global roster and the per-Bot attachment. */
    public static String normalize(String accountName) {
        Objects.requireNonNull(accountName, "accountName must not be null");
        return accountName.strip().toLowerCase(Locale.ROOT);
    }

    private record NamedBot(String displayName, String normalizedName) {
    }

    /** Immutable assignment copied to the Bot-local state on its next tick. */
    public record Assignment(
        String botName,
        SwarmRole role,
        String generalName,
        int generalSlotIndex,
        int squadSlotIndex,
        int generalCount,
        int squadSize
    ) {
        public Assignment {
            Objects.requireNonNull(botName, "botName must not be null");
            Objects.requireNonNull(role, "role must not be null");
            if (role == SwarmRole.NONE) {
                throw new IllegalArgumentException("NONE is represented by an absent assignment");
            }
            Objects.requireNonNull(generalName, "generalName must not be null");
            if (generalSlotIndex < 0 || generalCount < 1 || generalSlotIndex >= generalCount || squadSize < 0) {
                throw new IllegalArgumentException("invalid general/squad slot dimensions");
            }
            if (role == SwarmRole.GENERAL && (!botName.equalsIgnoreCase(generalName) || squadSlotIndex != -1)) {
                throw new IllegalArgumentException("a general must own its own name and has no squad slot");
            }
            if (role == SwarmRole.SOLDIER && (squadSlotIndex < 0 || squadSlotIndex >= squadSize)) {
                throw new IllegalArgumentException("a soldier must have a valid local squad slot");
            }
        }

        /** Slot within the applicable formation tier. */
        public int slotIndex() {
            return role == SwarmRole.GENERAL ? generalSlotIndex : squadSlotIndex;
        }
    }
}
