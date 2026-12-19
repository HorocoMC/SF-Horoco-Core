package com.soulfiremc.plugin.swarm.state;

import com.soulfiremc.plugin.swarm.formation.FormationSlotCalculator;
import com.soulfiremc.plugin.swarm.formation.PortalTransitQueue;
import com.soulfiremc.plugin.swarm.formation.SwarmCollisionAvoidance;
import com.soulfiremc.plugin.swarm.formation.SwarmRosterAllocator;
import com.soulfiremc.plugin.swarm.formation.SwarmTreeCompiler;
import com.soulfiremc.sfcore.api.context.DisposableAttachment;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;

import java.util.Objects;
import java.util.UUID;

/** O(1), Bot-local swarm assignment, target, and reusable formation scratch state. */
public final class SwarmState implements DisposableAttachment {
    private volatile String botName;
    private volatile String normalizedBotName;
    private volatile SwarmRole role = SwarmRole.NONE;
    private volatile String generalName;
    private volatile String parentName;
    private volatile String normalizedParentName;
    private volatile int tier;
    private volatile String tierTitle;
    private volatile int slotIndex = -1;
    private volatile int generalSlotIndex = -1;
    private volatile int generalCount;
    private volatile int squadSize;
    private volatile long rosterGeneration;
    private volatile long treeGeneration = Long.MIN_VALUE;
    private volatile double offsetRight;
    private volatile double offsetBack;
    private volatile double subtreeWidth;
    private volatile double subtreeDepth;
    private volatile UUID parentPlayerUuid;
    private volatile long nextParentLookupTick;
    private volatile String swarmChargeTarget;
    private volatile PortalTransitQueue.Session portalTransitSession;
    private volatile boolean charging;
    private volatile boolean surroundOnly;
    private volatile Entity surroundEntity;
    private long nextSurroundLookupTick;
    private volatile int chargeSlotIndex;
    private volatile int chargeSlotCount = 1;
    private volatile boolean hasAnchor;
    private volatile boolean inPosition;
    private long lastFormationSession = Long.MIN_VALUE;
    private volatile double anchorX;
    private volatile double anchorY;
    private volatile double anchorZ;
    private volatile float anchorYaw;
    private volatile boolean hasTarget;
    private volatile double targetX;
    private volatile double targetY;
    private volatile double targetZ;
    private volatile int targetLostTicks;
    private volatile double collisionAvoidanceX;
    private volatile double collisionAvoidanceZ;
    private volatile boolean collisionAvoidanceInitialized;
    private volatile boolean movementActive;
    private volatile long lastPositionPublishNanos;
    private volatile Object dimensionIdentity;
    private volatile String dimensionName;
    private volatile boolean disposed;

    private final FormationSlotCalculator.MutableOffset offsetScratch = new FormationSlotCalculator.MutableOffset();
    private final FormationSlotCalculator.MutablePosition positionScratch = new FormationSlotCalculator.MutablePosition();
    private final BlockPos.MutableBlockPos terrainProbeScratch = new BlockPos.MutableBlockPos();
    private final SwarmCollisionAvoidance.MutableOffset collisionAvoidanceScratch =
        new SwarmCollisionAvoidance.MutableOffset();

    public String botName() {
        return botName;
    }

    /** Returns a stable case-folded Bot key, computing it only when the account name changes. */
    public synchronized String normalizedBotName(String accountName) {
        if (accountName == null || accountName.isBlank()) {
            if (normalizedBotName != null) {
                botName = null;
                normalizedBotName = null;
            }
            return "";
        }
        if (normalizedBotName == null || !accountName.equals(botName)) {
            botName = accountName;
            normalizedBotName = SwarmRosterAllocator.normalize(accountName);
        }
        return normalizedBotName;
    }

    public SwarmRole role() {
        return role;
    }

    public String generalName() {
        return generalName;
    }

    public String parentName() {
        return parentName;
    }

    public String normalizedParentName() {
        return normalizedParentName;
    }

    public int tier() {
        return tier;
    }

    public String tierTitle() {
        return tierTitle;
    }

    public long treeGeneration() {
        return treeGeneration;
    }

    public double offsetRight() {
        return offsetRight;
    }

    public double offsetBack() {
        return offsetBack;
    }

    public double subtreeWidth() {
        return subtreeWidth;
    }

    public double subtreeDepth() {
        return subtreeDepth;
    }

    public UUID parentPlayerUuid() {
        return parentPlayerUuid;
    }

    public boolean isCharging() {
        return charging;
    }

    public boolean isSurroundOnly() {
        return surroundOnly;
    }

    /** Entity references are Bot-tick-owned and must be discarded when the world changes. */
    public Entity surroundEntity() {
        return surroundEntity;
    }

    public void setSurroundEntity(Entity entity) {
        surroundEntity = entity;
    }

    public boolean shouldLookupSurroundTarget(long tick) {
        if (tick < nextSurroundLookupTick) {
            return false;
        }
        nextSurroundLookupTick = tick > Long.MAX_VALUE - 10L ? Long.MAX_VALUE : tick + 10L;
        return true;
    }

    public PortalTransitQueue.Session portalTransitSession() {
        return portalTransitSession;
    }

    public synchronized void setPortalTransitSession(PortalTransitQueue.Session session) {
        if (!disposed) {
            portalTransitSession = session;
        }
    }

    public synchronized void clearPortalTransitSession() {
        portalTransitSession = null;
    }

    public String swarmChargeTarget() {
        return swarmChargeTarget;
    }

    public int chargeSlotIndex() {
        return chargeSlotIndex;
    }

    public int chargeSlotCount() {
        return chargeSlotCount;
    }

    /** Slot index in the general formation for a general or in its squad for a soldier. */
    public int slotIndex() {
        return slotIndex;
    }

    public int generalSlotIndex() {
        return generalSlotIndex;
    }

    public int generalCount() {
        return generalCount;
    }

    /** Number of soldiers assigned to this Bot's general. */
    public int squadSize() {
        return squadSize;
    }

    public long rosterGeneration() {
        return rosterGeneration;
    }

    /** Called on the owning Bot tick to initialize a new formation session once. */
    public synchronized boolean beginFormationSession(long session) {
        if (lastFormationSession == session) {
            return false;
        }
        lastFormationSession = session;
        return true;
    }

    public boolean inPosition() {
        return inPosition;
    }

    public synchronized boolean updateInPosition(double distanceSquared) {
        inPosition = inPosition ? distanceSquared <= 1.25D * 1.25D : distanceSquared <= 0.45D * 0.45D;
        return inPosition;
    }

    public boolean hasAnchor() {
        return hasAnchor;
    }

    public double anchorX() {
        return anchorX;
    }

    public double anchorY() {
        return anchorY;
    }

    public double anchorZ() {
        return anchorZ;
    }

    public float anchorYaw() {
        return anchorYaw;
    }

    public boolean hasTarget() {
        return hasTarget;
    }

    public double targetX() {
        return targetX;
    }

    public double targetY() {
        return targetY;
    }

    public double targetZ() {
        return targetZ;
    }

    public int targetLostTicks() {
        return targetLostTicks;
    }

    public boolean isMovementActive() {
        return movementActive;
    }

    public boolean isDisposed() {
        return disposed;
    }

    /** Caches the namespaced dimension/world key until Minecraft changes dimensions. */
    public synchronized String worldKey(Object dimensionKey) {
        Objects.requireNonNull(dimensionKey, "dimensionKey must not be null");
        if (dimensionName == null || !Objects.equals(dimensionIdentity, dimensionKey)) {
            dimensionIdentity = dimensionKey;
            dimensionName = dimensionKey.toString();
        }
        return dimensionName;
    }

    /** Compatibility alias retained for integrations that used the former dimension-name accessor. */
    public synchronized String dimensionName(Object dimensionKey) {
        return worldKey(dimensionKey);
    }

    /** Reusable, Bot-owned local geometry output; call only from this Bot's serialized tick. */
    public FormationSlotCalculator.MutableOffset offsetScratch() {
        return offsetScratch;
    }

    /** Reusable, Bot-owned world-coordinate output; call only from this Bot's serialized tick. */
    public FormationSlotCalculator.MutablePosition positionScratch() {
        return positionScratch;
    }

    /** Reusable, Bot-owned terrain probe; call only from this Bot's serialized tick. */
    public BlockPos.MutableBlockPos terrainProbeScratch() {
        return terrainProbeScratch;
    }

    /** Reusable, Bot-owned lateral collision output; call only from this Bot's serialized tick. */
    public SwarmCollisionAvoidance.MutableOffset collisionAvoidanceScratch() {
        return collisionAvoidanceScratch;
    }

    public boolean hasCollisionAvoidanceSample() {
        return collisionAvoidanceInitialized;
    }

    public double collisionAvoidanceX() {
        return collisionAvoidanceX;
    }

    public double collisionAvoidanceZ() {
        return collisionAvoidanceZ;
    }

    /** Smooths a new offset so close Bot contacts do not produce a one-tick steering snap. */
    public synchronized void updateCollisionAvoidance(double desiredX, double desiredZ) {
        if (disposed || !Double.isFinite(desiredX) || !Double.isFinite(desiredZ)) {
            resetCollisionAvoidance();
            return;
        }
        var nextX = collisionAvoidanceX + (desiredX - collisionAvoidanceX) * 0.35D;
        var nextZ = collisionAvoidanceZ + (desiredZ - collisionAvoidanceZ) * 0.35D;
        var magnitude = Math.hypot(nextX, nextZ);
        if (magnitude > SwarmCollisionAvoidance.MAX_LATERAL_OFFSET) {
            var scale = SwarmCollisionAvoidance.MAX_LATERAL_OFFSET / magnitude;
            nextX *= scale;
            nextZ *= scale;
        }
        collisionAvoidanceX = nextX;
        collisionAvoidanceZ = nextZ;
        collisionAvoidanceInitialized = true;
    }

    /** Gradually lets the Bot return to its exact formation slot between scheduled peer scans. */
    public synchronized void decayCollisionAvoidance() {
        if (disposed || !collisionAvoidanceInitialized) {
            return;
        }
        collisionAvoidanceX *= 0.82D;
        collisionAvoidanceZ *= 0.82D;
        if (Math.abs(collisionAvoidanceX) < 0.005D && Math.abs(collisionAvoidanceZ) < 0.005D) {
            collisionAvoidanceX = 0.0D;
            collisionAvoidanceZ = 0.0D;
        }
    }

    public synchronized void resetCollisionAvoidance() {
        collisionAvoidanceX = 0.0D;
        collisionAvoidanceZ = 0.0D;
        collisionAvoidanceInitialized = false;
        collisionAvoidanceScratch.set(0.0D, 0.0D);
    }

    /** Copies an immutable roster assignment into this Bot's fixed-size attachment. */
    public synchronized void applyAssignment(SwarmRosterAllocator.Assignment assignment, long generation) {
        if (disposed) {
            return;
        }
        if (assignment == null) {
            clearAssignment(generation);
            return;
        }
        if (rosterGeneration == generation && role == assignment.role()
            && Objects.equals(botName, assignment.botName())
            && Objects.equals(generalName, assignment.generalName())
            && slotIndex == assignment.slotIndex()
            && generalSlotIndex == assignment.generalSlotIndex()
            && generalCount == assignment.generalCount()
            && squadSize == assignment.squadSize()) {
            return;
        }
        botName = assignment.botName();
        normalizedBotName = SwarmRosterAllocator.normalize(botName);
        role = assignment.role();
        generalName = assignment.generalName();
        parentName = assignment.generalName();
        normalizedParentName = SwarmRosterAllocator.normalize(parentName);
        tier = assignment.role() == SwarmRole.GENERAL ? 1 : 2;
        tierTitle = assignment.role() == SwarmRole.GENERAL ? "General" : "Soldier";
        slotIndex = assignment.slotIndex();
        generalSlotIndex = assignment.generalSlotIndex();
        generalCount = assignment.generalCount();
        squadSize = assignment.squadSize();
        rosterGeneration = generation;
        treeGeneration = generation;
        offsetRight = 0.0D;
        offsetBack = 0.0D;
        subtreeWidth = 0.0D;
        subtreeDepth = 0.0D;
        parentPlayerUuid = null;
        nextParentLookupTick = 0L;
        portalTransitSession = null;
        hasAnchor = false;
        inPosition = false;
        hasTarget = false;
        targetLostTicks = 0;
        resetCollisionAvoidance();
    }

    /** Copies one compiled N-tier node into this Bot's O(1) tick cache. */
    public synchronized void applyCompiledMember(
        SwarmTreeCompiler.CompiledMember member,
        long generation
    ) {
        if (disposed) {
            return;
        }
        if (member == null) {
            clearAssignment(generation);
            treeGeneration = generation;
            return;
        }
        if (treeGeneration == generation
            && Objects.equals(normalizedBotName, member.normalizedName())
            && Objects.equals(parentName, member.parentName())
            && tier == member.tier()
            && Objects.equals(tierTitle, member.title())
            && offsetRight == member.offsetRight()
            && offsetBack == member.offsetBack()) {
            return;
        }

        botName = member.botName();
        normalizedBotName = member.normalizedName();
        parentName = member.parentName();
        normalizedParentName = member.normalizedParentName();
        generalName = member.tierOneAncestorName();
        role = member.tier() == 1 ? SwarmRole.GENERAL : SwarmRole.SOLDIER;
        tier = member.tier();
        tierTitle = member.title();
        slotIndex = member.siblingIndex();
        generalSlotIndex = member.tierOneSlotIndex();
        generalCount = member.tierOneCount();
        squadSize = member.siblingCount();
        rosterGeneration = generation;
        treeGeneration = generation;
        offsetRight = member.offsetRight();
        offsetBack = member.offsetBack();
        subtreeWidth = member.subtreeWidth();
        subtreeDepth = member.subtreeDepth();
        parentPlayerUuid = null;
        nextParentLookupTick = 0L;
        portalTransitSession = null;
        hasAnchor = false;
        inPosition = false;
        hasTarget = false;
        targetLostTicks = 0;
        resetCollisionAvoidance();
    }

    /** Removes the roster slot but retains this attachment for status and clean re-assignment. */
    public synchronized void clearAssignment(long generation) {
        if (disposed) {
            return;
        }
        role = SwarmRole.NONE;
        generalName = null;
        parentName = null;
        normalizedParentName = null;
        tier = 0;
        tierTitle = null;
        slotIndex = -1;
        generalSlotIndex = -1;
        generalCount = 0;
        squadSize = 0;
        rosterGeneration = generation;
        treeGeneration = generation;
        swarmChargeTarget = null;
        charging = false;
        surroundOnly = false;
        surroundEntity = null;
        nextSurroundLookupTick = 0L;
        chargeSlotIndex = 0;
        chargeSlotCount = 1;
        movementActive = false;
        offsetRight = 0.0D;
        offsetBack = 0.0D;
        subtreeWidth = 0.0D;
        subtreeDepth = 0.0D;
        parentPlayerUuid = null;
        nextParentLookupTick = 0L;
        portalTransitSession = null;
        hasAnchor = false;
        inPosition = false;
        hasTarget = false;
        targetLostTicks = 0;
        resetCollisionAvoidance();
    }

    public synchronized void setParentPlayerUuid(UUID parentUuid) {
        if (disposed) {
            return;
        }
        parentPlayerUuid = parentUuid;
    }

    public synchronized void clearParentPlayerUuid() {
        parentPlayerUuid = null;
    }

    /** Limits unresolved name scans to once every ten Bot ticks; cached UUID lookup remains O(1). */
    public synchronized boolean shouldLookupParentByName(long currentTick) {
        if (disposed || currentTick < nextParentLookupTick) {
            return false;
        }
        nextParentLookupTick = currentTick > Long.MAX_VALUE - 10L ? Long.MAX_VALUE : currentTick + 10L;
        return true;
    }

    public synchronized void startSwarmCharge(String targetName) {
        var count = Math.max(1, squadSize);
        var index = slotIndex < 0 ? 0 : Math.min(slotIndex, count - 1);
        startSwarmCharge(targetName, index, count);
    }

    /** Starts a swarm-owned attack and stores its stable ring slot for target encirclement. */
    public synchronized void startSwarmCharge(String targetName, int slotIndex, int memberCount) {
        if (disposed) {
            return;
        }
        var checked = Objects.requireNonNull(targetName, "targetName must not be null").strip();
        if (checked.isEmpty()) {
            throw new IllegalArgumentException("targetName must not be blank");
        }
        if (memberCount < 1 || slotIndex < 0 || slotIndex >= memberCount) {
            throw new IllegalArgumentException("charge slot must identify a member in a non-empty group");
        }
        swarmChargeTarget = checked;
        surroundOnly = false;
        surroundEntity = null;
        nextSurroundLookupTick = 0L;
        charging = true;
        chargeSlotIndex = slotIndex;
        chargeSlotCount = memberCount;
        targetLostTicks = 0;
        resetCollisionAvoidance();
    }

    /** Non-combat drill: occupy ring slots around a visible named entity. */
    public synchronized void startSwarmSurround(String targetName, int slotIndex, int memberCount) {
        startSwarmCharge(targetName, slotIndex, memberCount);
        if (!disposed) {
            surroundOnly = true;
        }
    }

    /** Clears the charge marker and reports whether this Bot had a swarm-owned combat action. */
    public synchronized boolean takeSwarmCharge() {
        if (!charging) {
            return false;
        }
        charging = false;
        surroundOnly = false;
        surroundEntity = null;
        nextSurroundLookupTick = 0L;
        swarmChargeTarget = null;
        chargeSlotIndex = 0;
        chargeSlotCount = 1;
        targetLostTicks = 0;
        return true;
    }

    public synchronized void setAnchor(double x, double y, double z, float yaw) {
        if (disposed || !Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z) || !Float.isFinite(yaw)) {
            hasAnchor = false;
            return;
        }
        anchorX = x;
        anchorY = y;
        anchorZ = z;
        anchorYaw = yaw;
        hasAnchor = true;
    }

    public synchronized void clearAnchor() {
        inPosition = false;
        hasAnchor = false;
    }

    public synchronized void setTarget(double x, double y, double z) {
        if (disposed || !Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            hasTarget = false;
            return;
        }
        targetX = x;
        targetY = y;
        targetZ = z;
        hasTarget = true;
        targetLostTicks = 0;
    }

    public synchronized void clearTarget() {
        hasTarget = false;
    }

    public synchronized int incrementTargetLostTicks() {
        if (!disposed && targetLostTicks < Integer.MAX_VALUE) {
            targetLostTicks++;
        }
        return targetLostTicks;
    }

    public synchronized boolean markMovementActive() {
        if (disposed) {
            return false;
        }
        movementActive = true;
        return true;
    }

    /** Returns and clears the one-bit movement ownership marker. */
    public synchronized boolean takeMovementActive() {
        if (!movementActive) {
            return false;
        }
        movementActive = false;
        return true;
    }

    /** Throttles shared position snapshots without allocating a timestamp wrapper per tick. */
    public synchronized boolean shouldPublishPosition(long nowNanos, long minimumIntervalNanos) {
        if (disposed || minimumIntervalNanos < 0L) {
            return false;
        }
        if (lastPositionPublishNanos != 0L && nowNanos - lastPositionPublishNanos < minimumIntervalNanos) {
            return false;
        }
        lastPositionPublishNanos = nowNanos;
        return true;
    }

    @Override
    public synchronized void dispose() {
        if (disposed) {
            return;
        }
        disposed = true;
        role = SwarmRole.NONE;
        generalName = null;
        parentName = null;
        normalizedParentName = null;
        tier = 0;
        tierTitle = null;
        slotIndex = -1;
        generalSlotIndex = -1;
        generalCount = 0;
        squadSize = 0;
        treeGeneration = Long.MIN_VALUE;
        offsetRight = 0.0D;
        offsetBack = 0.0D;
        subtreeWidth = 0.0D;
        subtreeDepth = 0.0D;
        parentPlayerUuid = null;
        nextParentLookupTick = 0L;
        swarmChargeTarget = null;
        portalTransitSession = null;
        charging = false;
        surroundOnly = false;
        surroundEntity = null;
        nextSurroundLookupTick = 0L;
        chargeSlotIndex = 0;
        chargeSlotCount = 1;
        hasAnchor = false;
        inPosition = false;
        hasTarget = false;
        targetLostTicks = 0;
        movementActive = false;
        resetCollisionAvoidance();
        terrainProbeScratch.set(0, 0, 0);
        dimensionIdentity = null;
        dimensionName = null;
        botName = null;
        normalizedBotName = null;
    }
}
