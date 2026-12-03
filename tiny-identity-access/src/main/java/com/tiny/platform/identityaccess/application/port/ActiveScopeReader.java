package com.tiny.platform.identityaccess.application.port;

/** Reads the active request scope without coupling the application layer to a context holder. */
public interface ActiveScopeReader {

    boolean isPlatformScope();
}
