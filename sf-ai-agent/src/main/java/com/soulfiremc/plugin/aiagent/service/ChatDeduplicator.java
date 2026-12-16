package com.soulfiremc.plugin.aiagent.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/** Thread-safe global deduplication window for the same sender and public chat message. */
public final class ChatDeduplicator {
    private static final long WINDOW_NANOS = 2_500_000_000L;
    private static final int CLEANUP_THRESHOLD = 2_048;
    private static final ThreadLocal<MessageDigest> SHA_256 = ThreadLocal.withInitial(ChatDeduplicator::newSha256);

    private final ConcurrentMap<String, Long> seenAtNanos = new ConcurrentHashMap<>();

    /** Claims a sender/message pair if it has not been accepted during the last 2.5 seconds. */
    public boolean tryAccept(String sender, String message) {
        return tryAcceptAt(sender, message, System.nanoTime());
    }

    boolean tryAcceptAt(String sender, String message, long nowNanos) {
        var fingerprint = fingerprint(sender, message);
        while (true) {
            var previous = seenAtNanos.putIfAbsent(fingerprint, nowNanos);
            if (previous == null) {
                cleanupIfNeeded(nowNanos);
                return true;
            }
            if (nowNanos - previous < WINDOW_NANOS) {
                cleanupIfNeeded(nowNanos);
                return false;
            }
            if (seenAtNanos.replace(fingerprint, previous, nowNanos)) {
                cleanupIfNeeded(nowNanos);
                return true;
            }
        }
    }

    public void clear() {
        seenAtNanos.clear();
    }

    private void cleanupIfNeeded(long nowNanos) {
        if (seenAtNanos.size() <= CLEANUP_THRESHOLD) {
            return;
        }
        for (var entry : seenAtNanos.entrySet()) {
            if (nowNanos - entry.getValue() >= WINDOW_NANOS) {
                seenAtNanos.remove(entry.getKey(), entry.getValue());
            }
        }
    }

    private static String fingerprint(String sender, String message) {
        Objects.requireNonNull(sender, "sender must not be null");
        Objects.requireNonNull(message, "message must not be null");
        var digest = SHA_256.get();
        digest.reset();
        digest.update(sender.strip().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8));
        digest.update((byte) 0);
        digest.update(message.strip().getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(digest.digest());
    }

    private static MessageDigest newSha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException unavailable) {
            throw new ExceptionInInitializerError(unavailable);
        }
    }
}
