package com.hieu.edurepo.assistant.provider;

/** Request-scoped local-only routing; always close on the same worker thread. */
public final class LocalOnlyScope implements AutoCloseable {
    private static final ThreadLocal<Boolean> ACTIVE = ThreadLocal.withInitial(() -> false);
    private final boolean previous;
    private LocalOnlyScope() { previous = ACTIVE.get(); ACTIVE.set(true); }
    public static LocalOnlyScope open() { return new LocalOnlyScope(); }
    public static boolean active() { return ACTIVE.get(); }
    @Override public void close() { if (previous) ACTIVE.set(true); else ACTIVE.remove(); }
}
