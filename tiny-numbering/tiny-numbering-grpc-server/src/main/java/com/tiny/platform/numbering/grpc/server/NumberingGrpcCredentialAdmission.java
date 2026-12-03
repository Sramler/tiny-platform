package com.tiny.platform.numbering.grpc.server;

import org.springframework.security.oauth2.jwt.Jwt;

/** Composition-supplied native credential admission. JWT is already signature/issuer validated. */
public interface NumberingGrpcCredentialAdmission {
    /** Bind all request contexts on this callback thread and clear them on close. Never inherit caller threads. */
    Boundary bind(Jwt jwt);
    /** Clear even a rejected decoder call before any principal was bound. */
    void clear();
    interface Boundary extends AutoCloseable { @Override void close(); }
}
