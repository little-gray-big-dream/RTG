package com.maple.rtg.session;

/** Spring application events for business initialization and lobby/online listeners. */
public record PlayerLifecycle(Kind kind, PlayerIdentity player) {
    public enum Kind { INITIALIZED, LOGIN, EXIT }
}
