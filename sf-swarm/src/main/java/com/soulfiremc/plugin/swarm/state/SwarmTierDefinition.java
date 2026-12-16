package com.soulfiremc.plugin.swarm.state;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/** Immutable configuration for one intermediate Bot tier in the swarm tree. */
public record SwarmTierDefinition(int tier, String title, int targetSize, List<String> rosterNames) {
    public static final int MAX_TIER = 32;
    public static final int UNBOUNDED = Integer.MAX_VALUE;
    public static final int MAX_TITLE_LENGTH = 48;
    public static final int MAX_NAME_LENGTH = 64;

    public SwarmTierDefinition {
        if (tier < 1 || tier > MAX_TIER) {
            throw new IllegalArgumentException("tier must be between 1 and " + MAX_TIER);
        }
        title = validateTitle(title);
        if (targetSize < 1) {
            throw new IllegalArgumentException("tier target size must be at least one");
        }
        rosterNames = normalizeRoster(rosterNames);
    }

    public SwarmTierDefinition withTitleAndTarget(String nextTitle, int nextTargetSize) {
        return new SwarmTierDefinition(tier, nextTitle, nextTargetSize, rosterNames);
    }

    public SwarmTierDefinition withRoster(String nextTitle, List<String> nextRosterNames) {
        var checkedRoster = normalizeRoster(nextRosterNames);
        if (checkedRoster.isEmpty()) {
            throw new IllegalArgumentException("an explicit tier roster must contain at least one Bot name");
        }
        return new SwarmTierDefinition(tier, nextTitle, checkedRoster.size(), checkedRoster);
    }

    private static String validateTitle(String title) {
        Objects.requireNonNull(title, "tier title must not be null");
        var checked = title.strip();
        if (checked.isEmpty() || checked.length() > MAX_TITLE_LENGTH) {
            throw new IllegalArgumentException("tier title must contain 1.." + MAX_TITLE_LENGTH + " characters");
        }
        for (var index = 0; index < checked.length(); index++) {
            if (Character.isISOControl(checked.charAt(index))) {
                throw new IllegalArgumentException("tier title must not contain control characters");
            }
        }
        return checked;
    }

    private static List<String> normalizeRoster(List<String> names) {
        Objects.requireNonNull(names, "rosterNames must not be null");
        var unique = new HashMap<String, String>(names.size());
        for (var name : names) {
            var checked = validateName(name);
            var key = checked.toLowerCase(Locale.ROOT);
            var previous = unique.get(key);
            if (previous == null || checked.compareTo(previous) < 0) {
                unique.put(key, checked);
            }
        }
        var sorted = new ArrayList<>(unique.values());
        sorted.sort(Comparator.comparing((String name) -> name.toLowerCase(Locale.ROOT)).thenComparing(name -> name));
        return List.copyOf(sorted);
    }

    private static String validateName(String name) {
        Objects.requireNonNull(name, "Bot name must not be null");
        var checked = name.strip();
        if (checked.isEmpty() || checked.length() > MAX_NAME_LENGTH) {
            throw new IllegalArgumentException("Bot name must contain 1.." + MAX_NAME_LENGTH + " characters");
        }
        for (var index = 0; index < checked.length(); index++) {
            if (Character.isISOControl(checked.charAt(index))) {
                throw new IllegalArgumentException("Bot name must not contain control characters");
            }
        }
        return checked;
    }
}
