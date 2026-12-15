package com.soulfiremc.sfcore.api.context;

/**
 * A BotContext attachment that owns resources which must be released when detached.
 *
 * <p>The callback runs synchronously on the thread removing, replacing, clearing, or closing the
 * attachment. It should be quick and thread-safe. Exceptions are logged; other attachments are
 * still disposed. If an attachment also implements {@link BotContextAttachment}, its
 * {@code onDetach} callback takes precedence.</p>
 */
@FunctionalInterface
public interface DisposableAttachment extends AutoCloseable {
    /** Releases resources owned by this attachment. */
    void dispose() throws Exception;

    @Override
    default void close() throws Exception {
        dispose();
    }
}
