package com.soulfiremc.sfcore.api.context;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotResourceLockTest {
    @Test
    void higherPriorityPreemptsAndOnlyCurrentOwnerCanRelease() {
        var lock = new BotResourceLock();
        var resource = BotResourceLock.ResourceType.MAIN_HAND_ACTION;

        assertTrue(lock.tryAcquire(resource, "eat", ActionPriority.EAT_FOOD));
        assertFalse(lock.tryAcquire(resource, "attack", ActionPriority.COMBAT_FOLLOW));
        assertTrue(lock.tryAcquire(resource, "shield-emergency", ActionPriority.CRITICAL_SURVIVAL));
        assertFalse(lock.release(resource, "eat"));
        assertTrue(lock.isOwnedBy(resource, "shield-emergency"));
        assertTrue(lock.release(resource, "shield-emergency"));
        assertEquals(-1, lock.priorityOf(resource));
    }

    @Test
    void renewalPreventsExpiryAndAnUnrenewedLeaseExpiresByBotTick() {
        var lock = new BotResourceLock(2);
        var resource = BotResourceLock.ResourceType.MOVEMENT;

        assertTrue(lock.tryAcquire(resource, "follow", ActionPriority.COMBAT_FOLLOW));
        lock.advanceTick();
        assertTrue(lock.tryAcquire(resource, "follow", ActionPriority.COMBAT_FOLLOW));
        lock.advanceTick();
        assertTrue(lock.isOwnedBy(resource, "follow"));
        lock.advanceTick();
        assertFalse(lock.isOwnedBy(resource, "follow"));
    }

    @Test
    void oneTickSafetyLeaseBlocksLaterMovementAndExpiresBeforeTheNextTick() {
        var lock = new BotResourceLock();
        var resource = BotResourceLock.ResourceType.MOVEMENT;

        assertTrue(lock.tryAcquireForCurrentTick(resource, "bridge-cancel", ActionPriority.BRIDGE_CANCEL_HOLD));
        assertFalse(lock.tryAcquire(resource, "formation", ActionPriority.SWARM_FORMATION));
        assertEquals(ActionPriority.BRIDGE_CANCEL_HOLD.value(), lock.priorityOf(resource));

        lock.advanceTick();

        assertFalse(lock.isOwnedBy(resource, "bridge-cancel"));
        assertTrue(lock.tryAcquire(resource, "formation", ActionPriority.SWARM_FORMATION));
    }

    @Test
    void sameOwnerRenewalCannotAccidentallyDowngradeItsPriority() {
        var lock = new BotResourceLock();
        var resource = BotResourceLock.ResourceType.ROTATION;

        assertTrue(lock.tryAcquire(resource, "flight", ActionPriority.ELYTRA_FLIGHT));
        assertTrue(lock.tryAcquire(resource, "flight", ActionPriority.COMBAT_FOLLOW));

        assertEquals(ActionPriority.ELYTRA_FLIGHT.value(), lock.priorityOf(resource));
    }

    @Test
    void sharedPriorityBandsRemainOrderedAtTheRequiredValues() {
        assertEquals(100, ActionPriority.CRITICAL_SURVIVAL.value());
        assertEquals(90, ActionPriority.BRIDGE_CANCEL_HOLD.value());
        assertEquals(80, ActionPriority.ELYTRA_FLIGHT.value());
        assertEquals(60, ActionPriority.EAT_FOOD.value());
        assertEquals(40, ActionPriority.SHIELD_BLOCK.value());
        assertEquals(30, ActionPriority.SWARM_FORMATION.value());
        assertEquals(20, ActionPriority.COMBAT_FOLLOW.value());
    }

    @Test
    void resourcesAreIndependentAndClearDropsEveryLease() {
        var lock = new BotResourceLock();
        assertTrue(lock.tryAcquire(BotResourceLock.ResourceType.MOVEMENT, "flight", ActionPriority.ELYTRA_FLIGHT));
        assertTrue(lock.tryAcquire(BotResourceLock.ResourceType.CHEST_SLOT, "flight", ActionPriority.CRITICAL_SURVIVAL));

        lock.clear();

        assertEquals(-1, lock.priorityOf(BotResourceLock.ResourceType.MOVEMENT));
        assertEquals(-1, lock.priorityOf(BotResourceLock.ResourceType.CHEST_SLOT));
    }
}
