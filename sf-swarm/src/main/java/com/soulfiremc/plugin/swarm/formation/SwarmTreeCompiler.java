package com.soulfiremc.plugin.swarm.formation;

import com.soulfiremc.plugin.swarm.state.FormationShape;
import com.soulfiremc.plugin.swarm.state.SwarmTierDefinition;
import com.soulfiremc.plugin.swarm.state.SwarmGlobalConfig.PositionSnapshot;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.TreeMap;

/** Slow-path compiler for stable, arbitrary-depth swarm command trees and collision-aware layouts. */
public final class SwarmTreeCompiler {
    private static final double ENTITY_RADIUS = 0.5D;
    private static final double BRANCH_GAP = FormationSlotCalculator.BASE_SLOT_SPACING;
    private static final int MAX_HORIZONTAL_OFFSET = 30_000_000;

    public CompiledTree compile(
        String commanderName,
        FormationShape shape,
        List<SwarmTierDefinition> tierDefinitions,
        Map<String, String> parentOverrides,
        Collection<String> onlineBotNames,
        long generation,
        long configurationRevision,
        long rosterFingerprint
    ) {
        return compile(commanderName, shape, tierDefinitions, parentOverrides, onlineBotNames,
            generation, configurationRevision, rosterFingerprint, Map.of());
    }

    /** Compile using a slow-path snapshot of fresh positions, keyed by normalized game name. */
    public CompiledTree compile(
        String commanderName, FormationShape shape, List<SwarmTierDefinition> tierDefinitions,
        Map<String, String> parentOverrides, Collection<String> onlineBotNames, long generation,
        long configurationRevision, long rosterFingerprint, Map<String, PositionSnapshot> positions
    ) {
        Objects.requireNonNull(positions, "positions must not be null");
        var checkedCommander = requireName(commanderName, "commander name");
        Objects.requireNonNull(shape, "shape must not be null");
        Objects.requireNonNull(tierDefinitions, "tierDefinitions must not be null");
        Objects.requireNonNull(parentOverrides, "parentOverrides must not be null");
        Objects.requireNonNull(onlineBotNames, "onlineBotNames must not be null");

        var definitions = new TreeMap<Integer, SwarmTierDefinition>();
        for (var definition : tierDefinitions) {
            Objects.requireNonNull(definition, "tier definition must not be null");
            if (definitions.putIfAbsent(definition.tier(), definition) != null) {
                throw new IllegalArgumentException("duplicate tier definition: " + definition.tier());
            }
        }
        if (definitions.isEmpty()) {
            definitions.put(1, new SwarmTierDefinition(1, "Member", SwarmTierDefinition.UNBOUNDED, List.of()));
        }

        var commanderKey = normalize(checkedCommander);
        var onlineByKey = new HashMap<String, NamedBot>(onlineBotNames.size());
        for (var onlineName : onlineBotNames) {
            if (onlineName == null || onlineName.isBlank()) {
                continue;
            }
            var displayName = onlineName.strip();
            if (displayName.equalsIgnoreCase("<unknown>")) {
                continue;
            }
            var key = normalize(displayName);
            if (key.equals(commanderKey)) {
                continue;
            }
            var candidate = new NamedBot(displayName, key);
            var previous = onlineByKey.get(key);
            if (previous == null || displayName.compareTo(previous.displayName()) < 0) {
                onlineByKey.put(key, candidate);
            }
        }
        var orderedBots = new ArrayList<>(onlineByKey.values());
        orderedBots.sort(NAMED_BOT_ORDER);

        var warnings = new ArrayList<String>();
        var tierByBot = new HashMap<String, Integer>(orderedBots.size());
        for (var definition : definitions.values()) {
            for (var requestedName : definition.rosterNames()) {
                var key = normalize(requestedName);
                var online = onlineByKey.get(key);
                if (online == null) {
                    continue;
                }
                var previousTier = tierByBot.putIfAbsent(key, definition.tier());
                if (previousTier != null && previousTier != definition.tier()) {
                    warnings.add("Bot " + online.displayName() + " is listed in multiple tier rosters; tier "
                        + previousTier + " takes precedence.");
                }
            }
        }

        var onlineCountsByTier = new HashMap<Integer, Integer>();
        for (var tier : tierByBot.values()) {
            onlineCountsByTier.merge(tier, 1, Integer::sum);
        }
        var unassignedIndex = 0;
        for (var definition : definitions.values()) {
            var target = definition.targetSize();
            var assigned = onlineCountsByTier.getOrDefault(definition.tier(), 0);
            var remaining = target == SwarmTierDefinition.UNBOUNDED
                ? Integer.MAX_VALUE
                : Math.max(0, target - assigned);
            while (unassignedIndex < orderedBots.size() && remaining > 0) {
                var bot = orderedBots.get(unassignedIndex++);
                if (tierByBot.putIfAbsent(bot.normalizedName(), definition.tier()) == null) {
                    onlineCountsByTier.merge(definition.tier(), 1, Integer::sum);
                    remaining--;
                }
            }
        }
        var lastTier = definitions.lastKey();
        while (unassignedIndex < orderedBots.size()) {
            var bot = orderedBots.get(unassignedIndex++);
            if (tierByBot.putIfAbsent(bot.normalizedName(), lastTier) == null) {
                onlineCountsByTier.merge(lastTier, 1, Integer::sum);
            }
        }

        var root = new Node(checkedCommander, commanderKey, 0, "Commander");
        var nodesByKey = new HashMap<String, Node>(tierByBot.size());
        var nodesByTier = new TreeMap<Integer, ArrayList<Node>>();
        for (var bot : orderedBots) {
            var tier = tierByBot.get(bot.normalizedName());
            if (tier == null) {
                continue;
            }
            var definition = definitions.get(tier);
            var node = new Node(bot.displayName(), bot.normalizedName(), tier,
                definition == null ? "Tier " + tier : definition.title());
            nodesByKey.put(node.normalizedName, node);
            nodesByTier.computeIfAbsent(tier, ignored -> new ArrayList<>()).add(node);
        }
        for (var nodes : nodesByTier.values()) {
            nodes.sort(NODE_ORDER);
        }

        var normalizedOverrides = normalizeOverrides(parentOverrides);
        var cyclicOverrides = cyclicChildren(normalizedOverrides);
        var validOverrides = new HashMap<String, String>(normalizedOverrides.size());
        for (var entry : normalizedOverrides.entrySet()) {
            var child = nodesByKey.get(entry.getKey());
            if (child == null) {
                // Keep offline child overrides so they can become active again after reconnect.
                continue;
            }
            if (cyclicOverrides.contains(entry.getKey())) {
                warnings.add("Ignored cyclic parent override for " + child.name + ".");
                continue;
            }
            if (entry.getKey().equals(entry.getValue())) {
                warnings.add("Ignored self-parent override for " + child.name + ".");
                continue;
            }
            var parent = entry.getValue().equals(commanderKey) ? root : nodesByKey.get(entry.getValue());
            if (parent == null) {
                warnings.add("Ignored parent override for " + child.name + " because its parent is offline or unassigned.");
                continue;
            }
            if (parent.tier >= child.tier) {
                warnings.add("Ignored parent override for " + child.name + " because a parent must be in a higher tier.");
                continue;
            }
            validOverrides.put(entry.getKey(), entry.getValue());
        }

        Node previousNonEmptyTierParent = root;
        for (var tierEntry : nodesByTier.entrySet()) {
            var children = tierEntry.getValue();
            var parentCandidates = tierEntry.getKey() == 1
                ? List.of(root)
                : nodesByTier.lowerEntry(tierEntry.getKey()) == null
                    ? List.of(root)
                    : nodesByTier.get(nodesByTier.lowerKey(tierEntry.getKey()));
            if (parentCandidates == null || parentCandidates.isEmpty()) {
                parentCandidates = List.of(previousNonEmptyTierParent);
            }

            for (var child : children) {
                var overriddenParentKey = validOverrides.get(child.normalizedName);
                if (overriddenParentKey == null) {
                    continue;
                }
                var parent = overriddenParentKey.equals(commanderKey)
                    ? root
                    : nodesByKey.get(overriddenParentKey);
                if (parent != null) {
                    child.parent = parent;
                    parent.children.add(child);
                }
            }

            var parentLoads = new PriorityQueue<>(PARENT_LOAD_ORDER);
            for (var parent : parentCandidates) {
                parentLoads.add(new ParentLoad(parent, parent.children.size()));
            }
            for (var child : children) {
                if (child.parent != null) {
                    continue;
                }
                var load = parentLoads.remove();
                child.parent = load.parent();
                load.parent().children.add(child);
                parentLoads.add(new ParentLoad(load.parent(), load.childCount() + 1));
            }
            previousNonEmptyTierParent = children.getFirst();
        }

        validateCompiledTree(root, nodesByKey);
        layoutBottomUp(root, shape, positions);

        var members = new ArrayList<CompiledMember>(nodesByKey.size());
        var membersByKey = new HashMap<String, CompiledMember>(nodesByKey.size());
        for (var node : nodesByKey.values()) {
            var parent = Objects.requireNonNull(node.parent, "compiled node must have a parent");
            var siblingIndex = sortedSiblingIndex(parent, node);
            var firstTierAncestor = tierOneAncestor(node);
            var generalSlotIndex = firstTierAncestor == null ? -1 : sortedSiblingIndex(root, firstTierAncestor);
            var generalCount = root.children.size();
            var compiledMember = new CompiledMember(
                node.name,
                node.normalizedName,
                parent.name,
                parent.normalizedName,
                node.tier,
                node.title,
                siblingIndex,
                parent.children.size(),
                firstTierAncestor == null ? node.name : firstTierAncestor.name,
                generalSlotIndex,
                generalCount,
                node.children.size(),
                node.offsetRight,
                node.offsetBack,
                node.subtreeWidth,
                node.subtreeDepth);
            members.add(compiledMember);
            membersByKey.put(node.normalizedName, compiledMember);
        }
        members.sort(Comparator.comparingInt(CompiledMember::tier)
            .thenComparing(CompiledMember::normalizedName)
            .thenComparing(CompiledMember::botName));

        var tierSnapshots = new ArrayList<TierSnapshot>(definitions.size());
        for (var definition : definitions.values()) {
            var names = new ArrayList<String>();
            var nodes = nodesByTier.get(definition.tier());
            if (nodes != null) {
                for (var node : nodes) {
                    names.add(node.name);
                }
            }
            tierSnapshots.add(new TierSnapshot(
                definition.tier(),
                definition.title(),
                definition.targetSize(),
                names.size(),
                names));
        }

        return new CompiledTree(
            checkedCommander,
            commanderKey,
            shape,
            generation,
            configurationRevision,
            rosterFingerprint,
            root.subtreeWidth,
            root.subtreeDepth,
            membersByKey,
            members,
            tierSnapshots,
            warnings);
    }

    /** Returns a validation error, or null when the proposed override is safe for this tree. */
    public String validateParentOverride(
        String childName,
        String parentName,
        CompiledTree tree,
        Map<String, String> currentOverrides
    ) {
        Objects.requireNonNull(tree, "tree must not be null");
        Objects.requireNonNull(currentOverrides, "currentOverrides must not be null");
        final String childKey;
        final String parentKey;
        try {
            childKey = normalize(requireName(childName, "Bot name"));
            parentKey = normalize(requireName(parentName, "parent name"));
        } catch (IllegalArgumentException invalidName) {
            return invalidName.getMessage();
        }
        if (childKey.equals(parentKey)) {
            return "A Bot cannot be its own parent.";
        }
        var child = tree.membersByNormalizedName().get(childKey);
        if (child == null) {
            return "The child Bot must be online and assigned to a tier.";
        }
        var parentTier = parentKey.equals(tree.commanderKey())
            ? 0
            : tree.membersByNormalizedName().containsKey(parentKey)
                ? tree.membersByNormalizedName().get(parentKey).tier()
                : -1;
        if (parentTier < 0) {
            return "The parent must be the commander or an online Bot assigned to a tier.";
        }
        if (parentTier >= child.tier()) {
            return "A parent must be in a strictly higher tier than its child.";
        }
        var proposedOverrides = normalizeOverrides(currentOverrides);
        proposedOverrides.put(childKey, parentKey);
        if (!cyclicChildren(proposedOverrides).isEmpty()) {
            return "The parent override would create a cycle.";
        }
        return null;
    }

    private static Map<String, String> normalizeOverrides(Map<String, String> overrides) {
        var sorted = new TreeMap<String, String>();
        for (var entry : overrides.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null
                || entry.getKey().isBlank() || entry.getValue().isBlank()) {
                continue;
            }
            sorted.put(normalize(entry.getKey()), normalize(entry.getValue()));
        }
        return new LinkedHashMap<>(sorted);
    }

    private static Set<String> cyclicChildren(Map<String, String> overrides) {
        var states = new HashMap<String, Byte>(overrides.size());
        var cyclic = new HashSet<String>();
        var path = new ArrayList<String>();
        for (var start : overrides.keySet()) {
            if (states.getOrDefault(start, (byte) 0) == 2) {
                continue;
            }
            path.clear();
            var current = start;
            while (current != null) {
                var state = states.getOrDefault(current, (byte) 0);
                if (state == 1) {
                    var inCycle = false;
                    for (var node : path) {
                        if (node.equals(current)) {
                            inCycle = true;
                        }
                        if (inCycle) {
                            cyclic.add(node);
                        }
                    }
                    break;
                }
                if (state == 2) {
                    break;
                }
                states.put(current, (byte) 1);
                path.add(current);
                current = overrides.get(current);
            }
            for (var node : path) {
                states.put(node, (byte) 2);
            }
        }
        return cyclic;
    }

    private static void validateCompiledTree(Node root, Map<String, Node> nodes) {
        for (var node : nodes.values()) {
            var current = node;
            var depth = 0;
            while (current != root) {
                var parent = current.parent;
                if (parent == null || parent.tier >= current.tier) {
                    throw new IllegalArgumentException("compiled parent must always be in a strictly higher tier");
                }
                current = parent;
                depth++;
                if (depth > SwarmTierDefinition.MAX_TIER + 1) {
                    throw new IllegalArgumentException("compiled swarm tree contains a parent cycle");
                }
            }
        }
    }

    private static void layoutBottomUp(Node root, FormationShape shape, Map<String, PositionSnapshot> positions) {
        var ordered = new ArrayList<Node>();
        var pending = new ArrayList<Node>();
        pending.add(root);
        for (var index = 0; index < pending.size(); index++) {
            var node = pending.get(index);
            ordered.add(node);
            for (var child : node.children) {
                pending.add(child);
            }
        }
        for (var index = ordered.size() - 1; index >= 0; index--) {
            var node = ordered.get(index);
            node.children.sort(NODE_ORDER);
            layoutChildren(node, shape);
            assignLeafSlotsByPosition(node, positions);
        }
    }

    /** Preserve lateral order only when every sibling and its parent have usable same-world data.
     * Non-leaf branches retain their deterministic order and subtree geometry.
     */
    private static void assignLeafSlotsByPosition(Node parent, Map<String, PositionSnapshot> positions) {
        if (parent.children.size() < 2) {
            return;
        }
        var anchor = positions.get(parent.normalizedName);
        if (anchor == null) {
            return;
        }
        for (var child : parent.children) {
            var position = positions.get(child.normalizedName);
            if (!child.children.isEmpty() || position == null || !anchor.worldKey().equals(position.worldKey())) {
                return;
            }
        }
        // Geometry is already laid out. Sort the actual slots, rather than the row-major
        // indices: row-major order reverses lateral direction at every new row.
        var slots = new ArrayList<Slot>(parent.children.size());
        for (var child : parent.children) {
            slots.add(new Slot(child.offsetRight, child.offsetBack));
        }
        slots.sort(Comparator.comparingDouble(Slot::right).thenComparingDouble(Slot::back));
        var yaw = Math.toRadians(anchor.yaw());
        var rightX = -Math.cos(yaw);
        var rightZ = -Math.sin(yaw);
        parent.children.sort(Comparator
            .comparingDouble((Node child) -> {
                var position = positions.get(child.normalizedName);
                return (position.x() - anchor.x()) * rightX + (position.z() - anchor.z()) * rightZ;
            }).thenComparing(NODE_ORDER));
        for (var index = 0; index < parent.children.size(); index++) {
            var child = parent.children.get(index);
            var slot = slots.get(index);
            child.offsetRight = slot.right();
            child.offsetBack = slot.back();
        }
    }

    private record Slot(double right, double back) {
    }

    private static void layoutChildren(Node parent, FormationShape shape) {
        parent.subtreeRadius = ENTITY_RADIUS;
        parent.subtreeDepth = ENTITY_RADIUS;
        if (parent.children.isEmpty()) {
            parent.subtreeWidth = ENTITY_RADIUS * 2.0D;
            return;
        }

        var children = parent.children;
        var nextIndex = 0;
        var row = 0;
        var rowNear = ENTITY_RADIUS + BRANCH_GAP;
        var squareWidth = FormationSlotCalculator.adaptiveWingWidth(shape, children.size());
        while (nextIndex < children.size()) {
            final int rowCount;
            switch (shape) {
                case LINE -> rowCount = children.size();
                case COLUMN -> rowCount = 1;
                case SQUARE -> rowCount = Math.min(squareWidth, children.size() - nextIndex);
                case WEDGE -> rowCount = Math.min(row + 1, children.size() - nextIndex);
                default -> throw new IllegalStateException("Unhandled formation shape: " + shape);
            }

            var totalWidth = BRANCH_GAP * Math.max(0, rowCount - 1);
            for (var column = 0; column < rowCount; column++) {
                totalWidth += 2.0D * children.get(nextIndex + column).subtreeRadius;
            }
            var cursor = -totalWidth * 0.5D;
            var rowRear = rowNear;
            for (var column = 0; column < rowCount; column++) {
                var child = children.get(nextIndex + column);
                var radius = child.subtreeRadius;
                final double right;
                final double back;
                if (shape == FormationShape.COLUMN) {
                    right = 0.0D;
                    back = rowNear + radius;
                    rowRear = Math.max(rowRear, back + radius);
                } else {
                    right = cursor + radius;
                    back = rowNear + radius;
                    cursor = right + radius + BRANCH_GAP;
                    rowRear = Math.max(rowRear, back + radius);
                }
                if (!Double.isFinite(right) || !Double.isFinite(back)
                    || Math.abs(right) > MAX_HORIZONTAL_OFFSET || Math.abs(back) > MAX_HORIZONTAL_OFFSET) {
                    throw new IllegalArgumentException("formation subtree exceeds the supported coordinate range");
                }
                child.offsetRight = right;
                child.offsetBack = back;
                var childReach = Math.hypot(right, back) + radius;
                parent.subtreeRadius = Math.max(parent.subtreeRadius, childReach);
                parent.subtreeDepth = Math.max(parent.subtreeDepth, back + radius);
            }
            nextIndex += rowCount;
            row++;
            if (shape == FormationShape.COLUMN) {
                rowNear = rowRear + BRANCH_GAP;
            } else if (nextIndex < children.size()) {
                rowNear = rowRear + BRANCH_GAP;
            }
        }
        parent.subtreeWidth = parent.subtreeRadius * 2.0D;
        if (!Double.isFinite(parent.subtreeWidth) || !Double.isFinite(parent.subtreeDepth)) {
            throw new IllegalArgumentException("formation subtree dimensions must be finite");
        }
    }

    private static int sortedSiblingIndex(Node parent, Node child) {
        var index = 0;
        for (var sibling : parent.children) {
            if (sibling == child) {
                return index;
            }
            index++;
        }
        return -1;
    }

    private static Node tierOneAncestor(Node node) {
        var current = node;
        while (current != null && current.tier > 1) {
            current = current.parent;
        }
        return current != null && current.tier == 1 ? current : null;
    }

    private static String requireName(String name, String description) {
        Objects.requireNonNull(name, description + " must not be null");
        var checked = name.strip();
        if (checked.isEmpty() || checked.length() > SwarmTierDefinition.MAX_NAME_LENGTH) {
            throw new IllegalArgumentException(description + " must contain 1.."
                + SwarmTierDefinition.MAX_NAME_LENGTH + " characters");
        }
        for (var index = 0; index < checked.length(); index++) {
            if (Character.isISOControl(checked.charAt(index))) {
                throw new IllegalArgumentException(description + " must not contain control characters");
            }
        }
        return checked;
    }

    public static String normalize(String accountName) {
        return accountName.strip().toLowerCase(Locale.ROOT);
    }

    private static final Comparator<NamedBot> NAMED_BOT_ORDER = Comparator
        .comparing(NamedBot::normalizedName)
        .thenComparing(NamedBot::displayName);
    private static final Comparator<Node> NODE_ORDER = Comparator
        .comparing((Node node) -> node.normalizedName)
        .thenComparing(node -> node.name);
    private static final Comparator<ParentLoad> PARENT_LOAD_ORDER = Comparator
        .comparingInt(ParentLoad::childCount)
        .thenComparing(load -> load.parent().normalizedName)
        .thenComparing(load -> load.parent().name);

    private record NamedBot(String displayName, String normalizedName) {
    }

    private record ParentLoad(Node parent, int childCount) {
    }

    private static final class Node {
        private final String name;
        private final String normalizedName;
        private final int tier;
        private final String title;
        private final List<Node> children = new ArrayList<>();
        private Node parent;
        private double offsetRight;
        private double offsetBack;
        private double subtreeRadius = ENTITY_RADIUS;
        private double subtreeWidth = ENTITY_RADIUS * 2.0D;
        private double subtreeDepth = ENTITY_RADIUS;

        private Node(String name, String normalizedName, int tier, String title) {
            this.name = name;
            this.normalizedName = normalizedName;
            this.tier = tier;
            this.title = title;
        }
    }

    /** Bot-local immutable cache entry compiled only when configuration or online roster changes. */
    public record CompiledMember(
        String botName,
        String normalizedName,
        String parentName,
        String normalizedParentName,
        int tier,
        String title,
        int siblingIndex,
        int siblingCount,
        String tierOneAncestorName,
        int tierOneSlotIndex,
        int tierOneCount,
        int childCount,
        double offsetRight,
        double offsetBack,
        double subtreeWidth,
        double subtreeDepth
    ) {
        public CompiledMember {
            Objects.requireNonNull(botName, "botName must not be null");
            Objects.requireNonNull(normalizedName, "normalizedName must not be null");
            Objects.requireNonNull(parentName, "parentName must not be null");
            Objects.requireNonNull(normalizedParentName, "normalizedParentName must not be null");
            Objects.requireNonNull(title, "title must not be null");
            Objects.requireNonNull(tierOneAncestorName, "tierOneAncestorName must not be null");
            if (tier < 1 || siblingIndex < 0 || siblingCount < 1 || siblingIndex >= siblingCount
                || !Double.isFinite(offsetRight) || !Double.isFinite(offsetBack)
                || !Double.isFinite(subtreeWidth) || !Double.isFinite(subtreeDepth)) {
                throw new IllegalArgumentException("invalid compiled swarm member");
            }
        }
    }

    /** Immutable configured-tier view, including deterministic online roster order. */
    public record TierSnapshot(int tier, String title, int configuredTargetSize, int onlineMemberCount,
                               List<String> members) {
        public TierSnapshot {
            Objects.requireNonNull(title, "title must not be null");
            members = List.copyOf(Objects.requireNonNull(members, "members must not be null"));
        }
    }

    /** Immutable compiled command tree shared by all Bot-local tick states. */
    public record CompiledTree(
        String commanderName,
        String commanderKey,
        FormationShape shape,
        long generation,
        long configurationRevision,
        long rosterFingerprint,
        double subtreeWidth,
        double subtreeDepth,
        Map<String, CompiledMember> membersByNormalizedName,
        List<CompiledMember> members,
        List<TierSnapshot> tiers,
        List<String> warnings
    ) {
        public CompiledTree {
            Objects.requireNonNull(commanderName, "commanderName must not be null");
            Objects.requireNonNull(commanderKey, "commanderKey must not be null");
            Objects.requireNonNull(shape, "shape must not be null");
            if (!Double.isFinite(subtreeWidth) || !Double.isFinite(subtreeDepth)) {
                throw new IllegalArgumentException("compiled tree dimensions must be finite");
            }
            membersByNormalizedName = Map.copyOf(
                Objects.requireNonNull(membersByNormalizedName, "membersByNormalizedName must not be null"));
            members = List.copyOf(Objects.requireNonNull(members, "members must not be null"));
            tiers = List.copyOf(Objects.requireNonNull(tiers, "tiers must not be null"));
            warnings = List.copyOf(Objects.requireNonNull(warnings, "warnings must not be null"));
        }

        public boolean matches(long nextConfigurationRevision, long nextRosterFingerprint) {
            return configurationRevision == nextConfigurationRevision
                && rosterFingerprint == nextRosterFingerprint;
        }
    }
}
