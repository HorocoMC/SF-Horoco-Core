package com.soulfiremc.plugin.swarm.state;

import com.soulfiremc.plugin.swarm.api.SwarmStatusSnapshot;
import com.soulfiremc.plugin.swarm.api.SwarmTreeSnapshot;
import com.soulfiremc.plugin.swarm.formation.PortalTransitQueue;
import com.soulfiremc.plugin.swarm.formation.SwarmCollisionAvoidance;
import com.soulfiremc.plugin.swarm.formation.SwarmRosterAllocator;
import com.soulfiremc.plugin.swarm.formation.SwarmTreeCompiler;
import com.soulfiremc.sfcore.api.CoreAPI;
import com.soulfiremc.sfcore.api.context.BotContext;
import com.soulfiremc.sfcore.api.context.BotContextManager;
import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicLong;

/** Thread-safe swarm configuration, slow-path tree compiler, and same-world coordinate cache. */
public final class SwarmGlobalConfig {
    private static final SwarmGlobalConfig INSTANCE = new SwarmGlobalConfig();
    private static final long POSITION_STALE_NANOS = 5_000_000_000L;
    private static final long YAW_UPDATE_INTERVAL_NANOS = 50_000_000L;
    private static final float MAX_SHARED_YAW_STEP_DEGREES = 5.0F;
    private static final double MIN_COMMANDER_MOVEMENT_SPEED_SQUARED = 0.002D;
    private static final float FORWARD_LOOK_ALIGNMENT_DEGREES = 45.0F;
    private static final float RETREAT_LOOK_ALIGNMENT_DEGREES = 135.0F;
    private static final float INSPECTION_TURN_THRESHOLD_DEGREES = 85.0F;
    private static final float NORMAL_FORMATION_TURN_RATE = 4.5F;
    private static final float SPRINT_FORMATION_TURN_RATE = 12.0F;
    public static final int TURN_INTENT_CONFIRMATION_TICKS = 8;

    private final Object configurationLock = new Object();
    private final Object compilerLock = new Object();
    private final Object yawLock = new Object();
    private final AtomicLong nextTreeGeneration = new AtomicLong();
    private final ConcurrentMap<String, PositionSnapshot> botPositions = new ConcurrentHashMap<>();
    private final Map<String, SmoothedYaw> sharedYaws = new HashMap<>();
    private final SwarmTreeCompiler treeCompiler = new SwarmTreeCompiler();

    private float commanderFormationYaw;
    private boolean hasCommanderFormationYaw;
    private boolean manuallyLockedHeading;
    private long lastCommanderFormationTickNanos = Long.MIN_VALUE;
    private volatile int turnIntentTicks;
    private volatile TurnStatus turnStatus = TurnStatus.IDLE;

    private volatile TreeConfiguration configuration = new TreeConfiguration(
        false, "", FormationShape.SQUARE, 2, List.of(), Map.of(), 0L);
    private volatile SwarmTreeCompiler.CompiledTree compiledTree = emptyTree();
    private volatile PositionSnapshot commanderPosition;
    private volatile long formationSession;
    private volatile String commanderKey = "";

    private SwarmGlobalConfig() {
    }

    public static SwarmGlobalConfig getInstance() {
        return INSTANCE;
    }

    /** Starts a compatible two-tier tree: the requested Tier 1 leaders and an open Tier 2 roster. */
    public void start(String commanderName, FormationShape shape, int generalCount) {
        var checkedCommander = requireCommanderName(commanderName);
        Objects.requireNonNull(shape, "shape must not be null");
        if (generalCount < 1 || generalCount > SwarmRosterAllocator.MAX_GENERALS) {
            throw new IllegalArgumentException("general count must be between 1 and "
                + SwarmRosterAllocator.MAX_GENERALS);
        }

        synchronized (configurationLock) {
            var current = configuration;
            var previousCommanderKey = commanderKey;
            var nextCommanderKey = normalize(checkedCommander);
            var revision = current.revision() + 1L;
            commanderKey = nextCommanderKey;
            formationSession++;
            configuration = new TreeConfiguration(
                true,
                checkedCommander,
                shape,
                generalCount,
                List.of(
                    new SwarmTierDefinition(1, "General", generalCount, List.of()),
                    new SwarmTierDefinition(2, "Soldier", SwarmTierDefinition.UNBOUNDED, List.of())),
                Map.of(),
                revision);
            commanderPosition = null;
            synchronized (yawLock) {
                sharedYaws.remove(previousCommanderKey);
                sharedYaws.remove(nextCommanderKey);
                resetCommanderTurnState();
            }
        }
    }

    /** Re-enables a previously configured tree without discarding its tiers or parent overrides. */
    public void launch() {
        synchronized (configurationLock) {
            var current = configuration;
            if (current.commanderName().isBlank() || current.tiers().isEmpty()) {
                throw new IllegalStateException("Configure the swarm with #swarm start before launching it");
            }
            if (current.active()) {
                return;
            }
            formationSession++;
            configuration = current.withActive(true, current.revision() + 1L);
        }
    }

    /** Changes only when a formation is started or relaunched, not when its layout changes. */
    public long formationSession() {
        return formationSession;
    }

    /** Changes only the formation shape while retaining the commander and tier configuration. */
    public void setFormationShape(FormationShape shape) {
        Objects.requireNonNull(shape, "shape must not be null");
        synchronized (configurationLock) {
            var current = configuration;
            if (current.commanderName().isBlank()) {
                throw new IllegalStateException("Start the swarm before changing its formation");
            }
            if (current.formationShape() == shape) {
                return;
            }
            configuration = current.withShape(shape, current.revision() + 1L);
        }
    }

    /** Sets a tier title and target roster size; remaining Bots flow into the deepest tier. */
    public void configureTier(int tier, String title, int targetSize) {
        var checked = new SwarmTierDefinition(tier, title, targetSize, List.of());
        synchronized (configurationLock) {
            var current = requireConfigured(configuration);
            var tiers = new TreeMap<Integer, SwarmTierDefinition>();
            for (var existing : current.tiers()) {
                tiers.put(existing.tier(), existing);
            }
            var previous = tiers.get(tier);
            if (previous != null) {
                checked = new SwarmTierDefinition(tier, title, targetSize, previous.rosterNames());
            }
            tiers.put(tier, checked);
            var requestedCount = tier == 1 ? targetSize : current.requestedGeneralCount();
            configuration = current.withTiers(List.copyOf(tiers.values()), requestedCount, current.revision() + 1L);
        }
    }

    /** Pins named online Bots to a tier while preserving deterministic automatic failover. */
    public void configureTierRoster(int tier, String title, List<String> rosterNames) {
        var checked = new SwarmTierDefinition(tier, title, 1, rosterNames).withRoster(title, rosterNames);
        synchronized (configurationLock) {
            var current = requireConfigured(configuration);
            var tiers = new TreeMap<Integer, SwarmTierDefinition>();
            for (var existing : current.tiers()) {
                tiers.put(existing.tier(), existing);
            }
            tiers.put(tier, checked);
            var requestedCount = tier == 1 ? checked.targetSize() : current.requestedGeneralCount();
            configuration = current.withTiers(List.copyOf(tiers.values()), requestedCount, current.revision() + 1L);
        }
    }

    /** Validates and stores a child-to-parent override, rejecting cycles and invalid tier direction. */
    public void assignParent(String botName, String parentName) {
        var checkedBot = requireCommanderName(botName);
        var checkedParent = requireCommanderName(parentName);
        for (var attempt = 0; attempt < 3; attempt++) {
            var tree = compiledTree();
            var current = configuration;
            if (!current.active()) {
                throw new IllegalStateException("Launch the swarm before assigning Bot parents");
            }
            var rosterFingerprint = currentRosterFingerprint();
            if (tree.configurationRevision() != current.revision()
                || tree.rosterFingerprint() != rosterFingerprint) {
                continue;
            }
            var error = treeCompiler.validateParentOverride(
                checkedBot, checkedParent, tree, current.parentOverrides());
            if (error != null) {
                throw new IllegalArgumentException(error);
            }
            var childKey = normalize(checkedBot);
            var parentKey = normalize(checkedParent);
            synchronized (configurationLock) {
                var latest = configuration;
                if (latest.revision() != current.revision()
                    || currentRosterFingerprint() != tree.rosterFingerprint()) {
                    continue;
                }
                if (parentKey.equals(latest.parentOverrides().get(childKey))) {
                    return;
                }
                var overrides = new HashMap<>(latest.parentOverrides());
                overrides.put(childKey, parentKey);
                configuration = latest.withOverrides(overrides, latest.revision() + 1L);
                return;
            }
        }
        throw new IllegalStateException("The online roster changed while validating the parent assignment; retry it");
    }

    /** Removes a Bot's explicit parent override and restores deterministic automatic parenting. */
    public boolean clearParentOverride(String botName) {
        var key = normalize(requireCommanderName(botName));
        synchronized (configurationLock) {
            var current = configuration;
            if (!current.parentOverrides().containsKey(key)) {
                return false;
            }
            var overrides = new HashMap<>(current.parentOverrides());
            overrides.remove(key);
            configuration = current.withOverrides(overrides, current.revision() + 1L);
            return true;
        }
    }

    /** Stops scheduling and invalidates the active tree without mutating Bot state off-thread. */
    public void stop() {
        synchronized (configurationLock) {
            var current = configuration;
            if (!current.active()) {
                return;
            }
            configuration = current.withActive(false, current.revision() + 1L);
            commanderPosition = null;
            synchronized (yawLock) {
                resetCommanderTurnState();
            }
        }
    }

    /** Clears all global state during plugin shutdown. */
    public void shutdown() {
        synchronized (configurationLock) {
            var current = configuration;
            configuration = new TreeConfiguration(
                false, "", FormationShape.SQUARE, 2, List.of(), Map.of(), current.revision() + 1L);
            commanderKey = "";
        }
        synchronized (yawLock) {
            sharedYaws.clear();
            resetCommanderTurnState();
        }
        botPositions.clear();
        commanderPosition = null;
        compiledTree = emptyTree();
        PortalTransitQueue.clearAll();
    }

    /** Backwards-compatible compact settings view. */
    public Settings settings() {
        var current = configuration;
        return new Settings(current.active(), current.commanderName(), current.formationShape(),
            current.requestedGeneralCount(), current.revision());
    }

    /** Immutable configuration object used by command and API consumers. */
    public TreeConfiguration treeConfiguration() {
        return configuration;
    }

    public boolean isActive() {
        return configuration.active();
    }

    public long revision() {
        return configuration.revision();
    }

    public long rosterGeneration() {
        return compiledTree.generation();
    }

    /** Compatibility lookup; the coordinator uses the compiled Bot-local cache directly. */
    public SwarmRosterAllocator.Assignment assignmentFor(String accountName) {
        if (accountName == null || accountName.isBlank()) {
            return null;
        }
        return assignmentForNormalizedKey(normalize(accountName));
    }

    /** Allocation-free lookup when the caller already holds a normalized Bot key. */
    public SwarmRosterAllocator.Assignment assignmentForNormalizedKey(String normalizedAccountName) {
        if (normalizedAccountName == null || normalizedAccountName.isBlank()) {
            return null;
        }
        var member = compiledTree().membersByNormalizedName().get(normalizedAccountName);
        return legacyAssignment(member);
    }

    /** Publishes a Bot's own location; the dimension identifier is also the immutable world key. */
    public void observeBotPosition(
        String accountName,
        double x,
        double y,
        double z,
        float yaw,
        String worldKey,
        long nowNanos
    ) {
        observeBotPosition(accountName, x, y, z, yaw, worldKey, null, nowNanos);
    }

    /** Publishes a Bot's own location and UUID for constant-time same-world entity lookup. */
    public void observeBotPosition(
        String accountName,
        double x,
        double y,
        double z,
        float yaw,
        String worldKey,
        UUID playerUuid,
        long nowNanos
    ) {
        if (!validPosition(accountName, x, y, z, yaw, worldKey)) {
            return;
        }
        var displayName = accountName.strip();
        if (displayName.equalsIgnoreCase("<unknown>")) {
            return;
        }
        var key = normalize(displayName);
        final float publishedYaw;
        if (key.equals(commanderKey)) {
            synchronized (yawLock) {
                publishedYaw = hasCommanderFormationYaw ? commanderFormationYaw : normalizeYaw(yaw);
            }
        } else {
            publishedYaw = smoothYaw(key, yaw, nowNanos);
        }
        botPositions.put(key, new PositionSnapshot(displayName, x, y, z, publishedYaw, worldKey, playerUuid, nowNanos));
    }

    /** Stores a visible un-managed commander location for Bots that cannot see the entity locally. */
    public void observeCommanderPosition(
        String accountName,
        double x,
        double y,
        double z,
        float yaw,
        String worldKey,
        long nowNanos
    ) {
        if (accountName == null) {
            return;
        }
        observeCommanderPositionNormalized(accountName, normalize(accountName), x, y, z, yaw, worldKey, nowNanos);
    }

    /** Tick-path variant using the parent's already cached case-folded account key. */
    public void observeCommanderPositionNormalized(
        String accountName,
        String normalizedAccountName,
        double x,
        double y,
        double z,
        float yaw,
        String worldKey,
        long nowNanos
    ) {
        observeCommanderPositionNormalized(accountName, normalizedAccountName,
            x, y, z, yaw, worldKey, null, nowNanos);
    }

    /** Publishes a visible commander's UUID so followers can query its same-world entity in O(1). */
    public void observeCommanderPositionNormalized(
        String accountName,
        String normalizedAccountName,
        double x,
        double y,
        double z,
        float yaw,
        String worldKey,
        UUID playerUuid,
        long nowNanos
    ) {
        if (!validPosition(accountName, x, y, z, yaw, worldKey)
            || normalizedAccountName == null || normalizedAccountName.isBlank()) {
            return;
        }
        var current = configuration;
        if (!current.active() || !normalizedAccountName.equals(commanderKey)) {
            return;
        }
        var previous = commanderPosition;
        if (previous != null && nowNanos - previous.updatedAtNanos() < YAW_UPDATE_INTERVAL_NANOS) {
            return;
        }
        var smoothedYaw = smoothYaw(normalizedAccountName, yaw, nowNanos);
        commanderPosition = new PositionSnapshot(
            accountName.strip(), x, y, z, smoothedYaw, worldKey, playerUuid, nowNanos);
    }

    /** Returns a fresh same-world Bot or commander snapshot, never a coordinate from another world key. */
    public PositionSnapshot positionFor(String accountName, String worldKey, long nowNanos) {
        if (accountName == null || accountName.isBlank() || worldKey == null) {
            return null;
        }
        return positionForNormalizedKey(normalize(accountName), worldKey, nowNanos);
    }

    /** Allocation-free coordinate lookup for the Bot-local parent cache. */
    public PositionSnapshot positionForNormalizedKey(String normalizedAccountName, String worldKey, long nowNanos) {
        if (normalizedAccountName == null || normalizedAccountName.isBlank() || worldKey == null) {
            return null;
        }
        var key = normalizedAccountName;
        var current = configuration;
        var leaderPosition = commanderPosition;
        if (current.active() && key.equals(commanderKey)
            && isUsable(leaderPosition, worldKey, nowNanos)) {
            return leaderPosition;
        }
        var botPosition = botPositions.get(key);
        return isUsable(botPosition, worldKey, nowNanos) ? botPosition : null;
    }

    /** Returns a fresh parent/commander position even when it was last observed in another dimension. */
    public PositionSnapshot latestPositionForNormalizedKey(String normalizedAccountName, long nowNanos) {
        if (normalizedAccountName == null || normalizedAccountName.isBlank()) {
            return null;
        }
        var current = configuration;
        if (current.active() && normalizedAccountName.equals(commanderKey)) {
            var snapshot = commanderPosition;
            if (isFresh(snapshot, nowNanos)) {
                return snapshot;
            }
        }
        var snapshot = botPositions.get(normalizedAccountName);
        return isFresh(snapshot, nowNanos) ? snapshot : null;
    }

    /**
     * Computes one bounded same-world lateral avoidance offset from the shared position snapshots.
     * Call on the owning Bot tick and reuse the supplied scratch value.
     */
    public SwarmCollisionAvoidance.MutableOffset collisionAvoidanceOffset(
        String normalizedBotName,
        String worldKey,
        double x,
        double y,
        double z,
        float yaw,
        long nowNanos,
        SwarmCollisionAvoidance.MutableOffset output
    ) {
        return SwarmCollisionAvoidance.calculateOffset(
            normalizedBotName, worldKey, x, y, z, yaw, botPositions.values(), nowNanos, output);
    }

    /** Shared, wrap-aware yaw filter used by non-commander parents. */
    public float smoothedYawForNormalizedKey(String normalizedAccountName, float rawYaw, long nowNanos) {
        if (normalizedAccountName == null || normalizedAccountName.isBlank() || !Float.isFinite(rawYaw)) {
            return 0.0F;
        }
        return smoothYaw(normalizedAccountName, rawYaw, nowNanos);
    }

    /** Returns whether an already normalized account key is the configured commander's key. */
    public boolean isCommanderKey(String normalizedAccountName) {
        return normalizedAccountName != null && !normalizedAccountName.isEmpty()
            && normalizedAccountName.equals(commanderKey);
    }

    /**
     * Updates the shared commander's formation heading from look direction, movement vector, and sprint intent.
     * Calls from different Bot ticks are coalesced to one 20 TPS heading step under the yaw lock.
     */
    public float updateCommanderFormationYaw(
        String normalizedCommanderKey,
        float commanderYaw,
        double velocityX,
        double velocityZ,
        boolean isSprinting,
        long nowNanos
    ) {
        synchronized (yawLock) {
            var currentConfiguration = configuration;
            if (!currentConfiguration.active() || normalizedCommanderKey == null
                || !normalizedCommanderKey.equals(commanderKey)) {
                return Float.isFinite(commanderYaw) ? normalizeYaw(commanderYaw) : 0.0F;
            }
            if (!Float.isFinite(commanderYaw) || !Double.isFinite(velocityX) || !Double.isFinite(velocityZ)) {
                turnIntentTicks = 0;
                turnStatus = TurnStatus.STOPPED_LOCKED;
                lastCommanderFormationTickNanos = nowNanos;
                return hasCommanderFormationYaw ? commanderFormationYaw : 0.0F;
            }
            var normalizedCommanderYaw = normalizeYaw(commanderYaw);
            if (!hasCommanderFormationYaw) {
                commanderFormationYaw = normalizedCommanderYaw;
                hasCommanderFormationYaw = true;
            }

            var currentFormationYaw = commanderFormationYaw;
            var angleDelta = Math.abs(Mth.wrapDegrees(normalizedCommanderYaw - currentFormationYaw));
            var speedSq = velocityX * velocityX + velocityZ * velocityZ;
            if (!Double.isFinite(speedSq)) {
                turnIntentTicks = 0;
                turnStatus = TurnStatus.STOPPED_LOCKED;
                lastCommanderFormationTickNanos = nowNanos;
                return currentFormationYaw;
            }

            var movingForwardInLookDirection = false;
            var tacticalRetreat = false;
            if (speedSq >= MIN_COMMANDER_MOVEMENT_SPEED_SQUARED) {
                var moveYaw = (float) Math.toDegrees(Math.atan2(velocityZ, velocityX)) - 90.0F;
                var moveVsLookDelta = Math.abs(Mth.wrapDegrees(moveYaw - normalizedCommanderYaw));
                movingForwardInLookDirection = moveVsLookDelta < FORWARD_LOOK_ALIGNMENT_DEGREES;
                tacticalRetreat = moveVsLookDelta > RETREAT_LOOK_ALIGNMENT_DEGREES;
            }

            if (manuallyLockedHeading) {
                turnIntentTicks = 0;
                turnStatus = TurnStatus.MANUAL_LOCKED;
                lastCommanderFormationTickNanos = nowNanos;
                return currentFormationYaw;
            }
            if (speedSq < MIN_COMMANDER_MOVEMENT_SPEED_SQUARED) {
                turnIntentTicks = 0;
                turnStatus = TurnStatus.STOPPED_LOCKED;
                lastCommanderFormationTickNanos = nowNanos;
                return currentFormationYaw;
            }
            if (tacticalRetreat) {
                turnIntentTicks = 0;
                turnStatus = TurnStatus.RETREAT_LOCKED;
                lastCommanderFormationTickNanos = nowNanos;
                return currentFormationYaw;
            }

            var processFormationTick = shouldAdvanceCommanderFormationTick(nowNanos);
            var continuingEmergencyTurn = turnStatus == TurnStatus.EMERGENCY_TURN && angleDelta > 0.0F;
            if (movingForwardInLookDirection && isSprinting
                && (angleDelta > INSPECTION_TURN_THRESHOLD_DEGREES || continuingEmergencyTurn)) {
                turnIntentTicks = TURN_INTENT_CONFIRMATION_TICKS;
                turnStatus = TurnStatus.EMERGENCY_TURN;
                return processFormationTick
                    ? advanceCommanderFormationYaw(normalizedCommanderYaw, SPRINT_FORMATION_TURN_RATE)
                    : currentFormationYaw;
            }
            if (angleDelta <= INSPECTION_TURN_THRESHOLD_DEGREES) {
                turnIntentTicks = 0;
                turnStatus = TurnStatus.CRUISE_FOLLOW;
                return processFormationTick
                    ? advanceCommanderFormationYaw(normalizedCommanderYaw, NORMAL_FORMATION_TURN_RATE)
                    : currentFormationYaw;
            }
            if (!movingForwardInLookDirection) {
                turnIntentTicks = 0;
                turnStatus = TurnStatus.INSPECTION_HOLD;
                lastCommanderFormationTickNanos = nowNanos;
                return currentFormationYaw;
            }

            if (processFormationTick && turnIntentTicks < TURN_INTENT_CONFIRMATION_TICKS) {
                turnIntentTicks++;
            }
            if (turnIntentTicks < TURN_INTENT_CONFIRMATION_TICKS) {
                turnStatus = TurnStatus.TURN_CONFIRMING;
                return currentFormationYaw;
            }
            turnStatus = TurnStatus.CONFIRMED_TURN;
            return processFormationTick
                ? advanceCommanderFormationYaw(normalizedCommanderYaw, NORMAL_FORMATION_TURN_RATE)
                : currentFormationYaw;
        }
    }

    /** Publishes a position snapshot whose yaw is already filtered by the commander intent engine. */
    public void observeCommanderFormationPositionNormalized(
        String accountName,
        String normalizedAccountName,
        double x,
        double y,
        double z,
        float formationYaw,
        String worldKey,
        UUID playerUuid,
        long nowNanos
    ) {
        if (!validPosition(accountName, x, y, z, formationYaw, worldKey)
            || normalizedAccountName == null || normalizedAccountName.isBlank()) {
            return;
        }
        synchronized (yawLock) {
            var current = configuration;
            if (!current.active() || !normalizedAccountName.equals(commanderKey)) {
                return;
            }
            var previous = commanderPosition;
            if (previous != null) {
                var age = nowNanos - previous.updatedAtNanos();
                if (age >= 0L && age < YAW_UPDATE_INTERVAL_NANOS) {
                    return;
                }
            }
            var publishedYaw = hasCommanderFormationYaw ? commanderFormationYaw : normalizeYaw(formationYaw);
            commanderPosition = new PositionSnapshot(
                accountName.strip(), x, y, z, publishedYaw, worldKey, playerUuid, nowNanos);
        }
    }

    /** Locks the formation to its current heading until {@link #unlockFormationHeading()} is called. */
    public boolean lockFormationHeading() {
        if (!configuration.active()) {
            return false;
        }
        synchronized (yawLock) {
            if (!configuration.active()) {
                return false;
            }
            if (!hasCommanderFormationYaw && commanderPosition != null) {
                commanderFormationYaw = commanderPosition.yaw();
                hasCommanderFormationYaw = true;
            }
            manuallyLockedHeading = true;
            turnIntentTicks = 0;
            turnStatus = TurnStatus.MANUAL_LOCKED;
            lastCommanderFormationTickNanos = Long.MIN_VALUE;
            return true;
        }
    }

    /** Returns true when the manual heading lock was removed. */
    public boolean unlockFormationHeading() {
        synchronized (yawLock) {
            if (!manuallyLockedHeading) {
                return false;
            }
            manuallyLockedHeading = false;
            turnIntentTicks = 0;
            turnStatus = TurnStatus.IDLE;
            lastCommanderFormationTickNanos = Long.MIN_VALUE;
            return true;
        }
    }

    public TurnStatus turnStatus() {
        return turnStatus;
    }

    public int turnIntentTicks() {
        return turnIntentTicks;
    }

    public float commanderFormationYaw() {
        synchronized (yawLock) {
            return hasCommanderFormationYaw ? commanderFormationYaw : 0.0F;
        }
    }

    /** Actual follower rotation cap follows sprint-turn intent; normal movement remains deliberately smooth. */
    public float formationTurnRateDegreesPerTick() {
        return turnStatus == TurnStatus.EMERGENCY_TURN
            ? SPRINT_FORMATION_TURN_RATE
            : NORMAL_FORMATION_TURN_RATE;
    }

    /** True only while both compile fingerprints still match their live sources. */
    public boolean isCompiledTreeCurrent(SwarmTreeCompiler.CompiledTree tree) {
        return tree != null && tree.matches(configuration.revision(), currentRosterFingerprint());
    }

    /**
     * Returns the currently compiled tree. The common path is two version comparisons; sorting,
     * roster enumeration, parent validation, and layout happen only after a config or membership change.
     */
    public SwarmTreeCompiler.CompiledTree compiledTree() {
        var currentConfiguration = configuration;
        var currentTree = compiledTree;
        if (!currentConfiguration.active() || !CoreAPI.isEnabled()) {
            return currentTree;
        }
        var rosterFingerprint = currentRosterFingerprint();
        if (currentTree.matches(currentConfiguration.revision(), rosterFingerprint)) {
            return currentTree;
        }

        synchronized (compilerLock) {
            for (var attempt = 0; attempt < 3; attempt++) {
                currentConfiguration = configuration;
                if (!currentConfiguration.active() || !CoreAPI.isEnabled()) {
                    return compiledTree;
                }
                rosterFingerprint = currentRosterFingerprint();
                currentTree = compiledTree;
                if (currentTree.matches(currentConfiguration.revision(), rosterFingerprint)) {
                    return currentTree;
                }

                final BotContextManager manager;
                try {
                    manager = CoreAPI.botContextManager();
                } catch (IllegalStateException coreStopped) {
                    return compiledTree;
                }
                var contexts = manager.allContexts();
                var onlineNames = new ArrayList<String>(contexts.size());
                var onlineKeys = new HashSet<String>(contexts.size());
                for (var context : contexts) {
                    if (context == null || context.isClosed()) {
                        continue;
                    }
                    try {
                        if (context.connection().isDisconnecting()) {
                            continue;
                        }
                    } catch (IllegalStateException disconnected) {
                        continue;
                    }
                    var name = context.getBotName();
                    if (name == null || name.isBlank() || name.equalsIgnoreCase("<unknown>")) {
                        continue;
                    }
                    onlineNames.add(name);
                    onlineKeys.add(normalize(name));
                }

                if (manager.membershipRevision() != rosterFingerprint
                    || configuration.revision() != currentConfiguration.revision()) {
                    continue;
                }
                // Compile against one fresh snapshot; unknown, stale or cross-world positions
                // fall back to deterministic name ordering inside the compiler.
                var nowNanos = System.nanoTime();
                var positions = new HashMap<String, PositionSnapshot>();
                for (var entry : botPositions.entrySet()) {
                    if (isFresh(entry.getValue(), nowNanos)) {
                        positions.put(entry.getKey(), entry.getValue());
                    }
                }
                var commander = commanderPosition;
                if (isFresh(commander, nowNanos)) {
                    positions.put(normalize(currentConfiguration.commanderName()), commander);
                }
                var next = treeCompiler.compile(
                    currentConfiguration.commanderName(),
                    currentConfiguration.formationShape(),
                    currentConfiguration.tiers(),
                    currentConfiguration.parentOverrides(),
                    onlineNames,
                    nextTreeGeneration.incrementAndGet(),
                    currentConfiguration.revision(),
                    rosterFingerprint, positions);
                if (manager.membershipRevision() != rosterFingerprint
                    || configuration.revision() != currentConfiguration.revision()) {
                    continue;
                }
                compiledTree = next;
                pruneDisconnectedPositions(onlineKeys);
                return next;
            }
        }
        return compiledTree;
    }

    /** Legacy roster-refresh hook; now performs only a fingerprint-gated tree compilation. */
    public void refreshRosterIfDue(long ignoredNowNanos) {
        compiledTree();
    }

    /** Builds an immutable external-consumer view without exposing the mutable coordinate caches. */
    public SwarmTreeSnapshot treeSnapshot() {
        var current = configuration;
        var tree = compiledTree();
        var nowNanos = System.nanoTime();
        var root = commanderPosition;
        if (!isFresh(root, nowNanos)) {
            root = current.commanderName().isBlank() ? null : botPositions.get(normalize(current.commanderName()));
        }
        var rootKnown = isFresh(root, nowNanos);
        var tiers = new ArrayList<SwarmTreeSnapshot.TierSnapshot>(tree.tiers().size());
        for (var tier : tree.tiers()) {
            tiers.add(new SwarmTreeSnapshot.TierSnapshot(
                tier.tier(), tier.title(), tier.configuredTargetSize(), tier.onlineMemberCount(), tier.members()));
        }
        var members = new ArrayList<SwarmTreeSnapshot.NodeSnapshot>(tree.members().size());
        var commanderChildCount = 0;
        for (var member : tree.members()) {
            if (member.normalizedParentName().equals(tree.commanderKey())) {
                commanderChildCount++;
            }
        }
        var commanderNode = new SwarmTreeSnapshot.NodeSnapshot(
            current.commanderName(),
            "",
            0,
            "Commander",
            0,
            1,
            commanderChildCount,
            0.0D,
            0.0D,
            tree.subtreeWidth(),
            tree.subtreeDepth(),
            rootKnown,
            rootKnown ? root.worldKey() : "",
            rootKnown ? root.x() : 0.0D,
            rootKnown ? root.y() : 0.0D,
            rootKnown ? root.z() : 0.0D);
        for (var member : tree.members()) {
            var position = botPositions.get(member.normalizedName());
            var positionKnown = isFresh(position, nowNanos);
            members.add(new SwarmTreeSnapshot.NodeSnapshot(
                member.botName(),
                member.parentName(),
                member.tier(),
                member.title(),
                member.siblingIndex(),
                member.siblingCount(),
                member.childCount(),
                member.offsetRight(),
                member.offsetBack(),
                member.subtreeWidth(),
                member.subtreeDepth(),
                positionKnown,
                positionKnown ? position.worldKey() : "",
                positionKnown ? position.x() : 0.0D,
                positionKnown ? position.y() : 0.0D,
                positionKnown ? position.z() : 0.0D));
        }
        return new SwarmTreeSnapshot(
            current.active(),
            current.commanderName(),
            commanderNode,
            current.formationShape(),
            current.revision(),
            tree.generation(),
            tree.rosterFingerprint(),
            tree.subtreeWidth(),
            rootKnown,
            rootKnown ? root.worldKey() : "",
            rootKnown ? root.x() : 0.0D,
            rootKnown ? root.y() : 0.0D,
            rootKnown ? root.z() : 0.0D,
            tiers,
            members,
            tree.warnings());
    }

    /** Backwards-compatible role/slot snapshot; detailed N-tier data is available via treeSnapshot(). */
    public SwarmStatusSnapshot snapshot() {
        var current = configuration;
        var tree = compiledTree();
        var nowNanos = System.nanoTime();
        var membersByKey = new HashMap<String, SwarmStatusSnapshot.MemberSnapshot>(tree.members().size());
        var assignedGenerals = 0;
        var assignedSoldiers = 0;
        for (var member : tree.members()) {
            var role = member.tier() == 1 ? SwarmRole.GENERAL : SwarmRole.SOLDIER;
            if (role == SwarmRole.GENERAL) {
                assignedGenerals++;
            } else {
                assignedSoldiers++;
            }
            var position = botPositions.get(member.normalizedName());
            var positionKnown = isFresh(position, nowNanos);
            membersByKey.put(member.normalizedName(), new SwarmStatusSnapshot.MemberSnapshot(
                member.botName(),
                member.tierOneAncestorName(),
                role,
                member.siblingIndex(),
                member.tierOneSlotIndex(),
                positionKnown,
                positionKnown ? position.worldKey() : "",
                positionKnown ? position.x() : 0.0D,
                positionKnown ? position.y() : 0.0D,
                positionKnown ? position.z() : 0.0D));
        }
        var members = new ArrayList<SwarmStatusSnapshot.MemberSnapshot>(membersByKey.values());
        members.sort(Comparator.comparing((SwarmStatusSnapshot.MemberSnapshot member) -> normalize(member.botName()))
            .thenComparing(SwarmStatusSnapshot.MemberSnapshot::botName));

        var leader = commanderPosition;
        if (!isFresh(leader, nowNanos) && !current.commanderName().isBlank()) {
            leader = botPositions.get(normalize(current.commanderName()));
        }
        var leaderKnown = current.active() && isFresh(leader, nowNanos);
        return new SwarmStatusSnapshot(
            current.active(),
            current.commanderName(),
            current.formationShape(),
            current.requestedGeneralCount(),
            tree.members().size(),
            assignedGenerals,
            assignedSoldiers,
            current.revision() + tree.generation(),
            leaderKnown,
            leaderKnown ? leader.worldKey() : "",
            leaderKnown ? leader.x() : 0.0D,
            leaderKnown ? leader.y() : 0.0D,
            leaderKnown ? leader.z() : 0.0D,
            members);
    }

    private static SwarmRosterAllocator.Assignment legacyAssignment(SwarmTreeCompiler.CompiledMember member) {
        if (member == null) {
            return null;
        }
        if (member.tier() == 1) {
            return new SwarmRosterAllocator.Assignment(
                member.botName(), SwarmRole.GENERAL, member.botName(), member.siblingIndex(), -1,
                Math.max(1, member.siblingCount()), member.childCount());
        }
        var generalCount = Math.max(1, member.tierOneCount());
        var generalSlot = Math.max(0, member.tierOneSlotIndex());
        var squadSize = Math.max(1, member.siblingCount());
        var squadSlot = Math.min(member.siblingIndex(), squadSize - 1);
        return new SwarmRosterAllocator.Assignment(
            member.botName(), SwarmRole.SOLDIER, member.tierOneAncestorName(), generalSlot,
            squadSlot, Math.max(generalCount, generalSlot + 1), squadSize);
    }

    private void pruneDisconnectedPositions(HashSet<String> onlineKeys) {
        for (var entry : botPositions.entrySet()) {
            if (!onlineKeys.contains(entry.getKey())) {
                botPositions.remove(entry.getKey(), entry.getValue());
                synchronized (yawLock) {
                    sharedYaws.remove(entry.getKey());
                }
            }
        }
    }

    private boolean shouldAdvanceCommanderFormationTick(long nowNanos) {
        if (lastCommanderFormationTickNanos == Long.MIN_VALUE) {
            lastCommanderFormationTickNanos = nowNanos;
            return true;
        }
        var elapsedNanos = nowNanos - lastCommanderFormationTickNanos;
        if (elapsedNanos < 0L || elapsedNanos >= YAW_UPDATE_INTERVAL_NANOS) {
            lastCommanderFormationTickNanos = nowNanos;
            return true;
        }
        return false;
    }

    private float advanceCommanderFormationYaw(float commanderYaw, float maxDegreesPerTick) {
        var delta = Mth.wrapDegrees(commanderYaw - commanderFormationYaw);
        if (delta > maxDegreesPerTick) {
            delta = maxDegreesPerTick;
        } else if (delta < -maxDegreesPerTick) {
            delta = -maxDegreesPerTick;
        }
        commanderFormationYaw = normalizeYaw(commanderFormationYaw + delta);
        return commanderFormationYaw;
    }

    /** Must be called while holding {@code yawLock}. */
    private void resetCommanderTurnState() {
        commanderFormationYaw = 0.0F;
        hasCommanderFormationYaw = false;
        manuallyLockedHeading = false;
        turnIntentTicks = 0;
        turnStatus = TurnStatus.IDLE;
        lastCommanderFormationTickNanos = Long.MIN_VALUE;
    }

    private float smoothYaw(String normalizedAccountName, float requestedYaw, long nowNanos) {
        var normalizedYaw = normalizeYaw(requestedYaw);
        synchronized (yawLock) {
            var current = sharedYaws.get(normalizedAccountName);
            if (current == null) {
                sharedYaws.put(normalizedAccountName, new SmoothedYaw(normalizedYaw, nowNanos));
                return normalizedYaw;
            }
            var age = nowNanos - current.updatedAtNanos();
            if (age >= 0L && age < YAW_UPDATE_INTERVAL_NANOS) {
                return current.yaw();
            }
            var delta = normalizeYaw(normalizedYaw - current.yaw());
            if (delta > MAX_SHARED_YAW_STEP_DEGREES) {
                delta = MAX_SHARED_YAW_STEP_DEGREES;
            } else if (delta < -MAX_SHARED_YAW_STEP_DEGREES) {
                delta = -MAX_SHARED_YAW_STEP_DEGREES;
            }
            var smoothed = normalizeYaw(current.yaw() + delta);
            sharedYaws.put(normalizedAccountName, new SmoothedYaw(smoothed, nowNanos));
            return smoothed;
        }
    }

    private long currentRosterFingerprint() {
        if (!CoreAPI.isEnabled()) {
            return -1L;
        }
        try {
            return CoreAPI.botContextManager().membershipRevision();
        } catch (IllegalStateException coreStopped) {
            return -1L;
        }
    }

    private static TreeConfiguration requireConfigured(TreeConfiguration current) {
        if (current.commanderName().isBlank()) {
            throw new IllegalStateException("Start the swarm before configuring tiers");
        }
        return current;
    }

    private static String requireCommanderName(String commanderName) {
        Objects.requireNonNull(commanderName, "commanderName must not be null");
        var checkedName = commanderName.strip();
        if (checkedName.isEmpty() || checkedName.length() > SwarmTierDefinition.MAX_NAME_LENGTH) {
            throw new IllegalArgumentException("commander or Bot name must contain 1.."
                + SwarmTierDefinition.MAX_NAME_LENGTH + " characters");
        }
        for (var index = 0; index < checkedName.length(); index++) {
            if (Character.isISOControl(checkedName.charAt(index))) {
                throw new IllegalArgumentException("commander or Bot name must not contain control characters");
            }
        }
        return checkedName;
    }

    private static boolean validPosition(
        String accountName,
        double x,
        double y,
        double z,
        float yaw,
        String worldKey
    ) {
        return accountName != null && !accountName.isBlank()
            && Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z)
            && Float.isFinite(yaw) && worldKey != null && !worldKey.isBlank();
    }

    private static boolean isUsable(PositionSnapshot position, String worldKey, long nowNanos) {
        return isFresh(position, nowNanos) && position.worldKey().equals(worldKey);
    }

    private static boolean isFresh(PositionSnapshot position, long nowNanos) {
        if (position == null) {
            return false;
        }
        var ageNanos = nowNanos - position.updatedAtNanos();
        return ageNanos >= 0L && ageNanos <= POSITION_STALE_NANOS;
    }

    private static String normalize(String accountName) {
        return SwarmRosterAllocator.normalize(accountName);
    }

    private static float normalizeYaw(float yaw) {
        if (!Float.isFinite(yaw)) {
            return 0.0F;
        }
        var normalized = yaw % 360.0F;
        if (normalized > 180.0F) {
            normalized -= 360.0F;
        } else if (normalized < -180.0F) {
            normalized += 360.0F;
        }
        return normalized;
    }

    private static SwarmTreeCompiler.CompiledTree emptyTree() {
        return new SwarmTreeCompiler.CompiledTree(
            "", "", FormationShape.SQUARE, 0L, 0L, -1L, 1.0D, 0.5D, Map.of(), List.of(), List.of(), List.of());
    }

    public enum TurnStatus {
        IDLE,
        MANUAL_LOCKED,
        STOPPED_LOCKED,
        RETREAT_LOCKED,
        INSPECTION_HOLD,
        TURN_CONFIRMING,
        CONFIRMED_TURN,
        EMERGENCY_TURN,
        CRUISE_FOLLOW
    }

    private record SmoothedYaw(float yaw, long updatedAtNanos) {
    }

    /** Immutable configuration snapshot atomically consumed by the slow-path tree compiler. */
    public record TreeConfiguration(
        boolean active,
        String commanderName,
        FormationShape formationShape,
        int requestedGeneralCount,
        List<SwarmTierDefinition> tiers,
        Map<String, String> parentOverrides,
        long revision
    ) {
        public TreeConfiguration {
            commanderName = Objects.requireNonNullElse(commanderName, "");
            formationShape = Objects.requireNonNull(formationShape, "formationShape must not be null");
            tiers = List.copyOf(Objects.requireNonNull(tiers, "tiers must not be null"));
            var normalizedOverrides = new HashMap<String, String>();
            for (var entry : Objects.requireNonNull(parentOverrides, "parentOverrides must not be null").entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null
                    && !entry.getKey().isBlank() && !entry.getValue().isBlank()) {
                    normalizedOverrides.put(normalize(entry.getKey()), normalize(entry.getValue()));
                }
            }
            parentOverrides = Map.copyOf(normalizedOverrides);
            if (requestedGeneralCount < 1) {
                throw new IllegalArgumentException("requestedGeneralCount must be positive");
            }
        }

        private TreeConfiguration withActive(boolean nextActive, long nextRevision) {
            return new TreeConfiguration(nextActive, commanderName, formationShape, requestedGeneralCount,
                tiers, parentOverrides, nextRevision);
        }

        private TreeConfiguration withShape(FormationShape nextShape, long nextRevision) {
            return new TreeConfiguration(active, commanderName, nextShape, requestedGeneralCount,
                tiers, parentOverrides, nextRevision);
        }

        private TreeConfiguration withTiers(List<SwarmTierDefinition> nextTiers, int nextGeneralCount,
                                            long nextRevision) {
            return new TreeConfiguration(active, commanderName, formationShape, nextGeneralCount,
                nextTiers, parentOverrides, nextRevision);
        }

        private TreeConfiguration withOverrides(Map<String, String> nextOverrides, long nextRevision) {
            return new TreeConfiguration(active, commanderName, formationShape, requestedGeneralCount,
                tiers, nextOverrides, nextRevision);
        }
    }

    /** Legacy settings record retained for existing integrations. */
    public record Settings(
        boolean active,
        String commanderName,
        FormationShape formationShape,
        int requestedGeneralCount,
        long revision
    ) {
        public Settings {
            Objects.requireNonNull(commanderName, "commanderName must not be null");
            Objects.requireNonNull(formationShape, "formationShape must not be null");
        }
    }

    /** Immutable coordinate snapshot with the dimension's resource key used as its world identity. */
    public record PositionSnapshot(
        String accountName,
        double x,
        double y,
        double z,
        float yaw,
        String worldKey,
        UUID playerUuid,
        long updatedAtNanos
    ) {
        public PositionSnapshot(String accountName, double x, double y, double z, float yaw,
                                String worldKey, long updatedAtNanos) {
            this(accountName, x, y, z, yaw, worldKey, null, updatedAtNanos);
        }

        public PositionSnapshot {
            Objects.requireNonNull(accountName, "accountName must not be null");
            Objects.requireNonNull(worldKey, "worldKey must not be null");
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z) || !Float.isFinite(yaw)) {
                throw new IllegalArgumentException("coordinate snapshot must be finite");
            }
        }

        /** Compatibility alias for consumers that used the old dimension field. */
        public String dimension() {
            return worldKey;
        }
    }
}
