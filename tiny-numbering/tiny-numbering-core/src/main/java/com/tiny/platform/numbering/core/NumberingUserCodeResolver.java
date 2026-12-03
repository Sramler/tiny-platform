package com.tiny.platform.numbering.core;

@FunctionalInterface
public interface NumberingUserCodeResolver {
    String resolve(String authenticatedActorId);

    static NumberingUserCodeResolver identity() {
        return actorId -> actorId;
    }
}
