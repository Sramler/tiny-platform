package com.tiny.platform.identityaccess.application.model;

import java.time.Instant;
import java.util.Objects;

/** Trusted transport lifetime calculations. Inputs come from verified JWT or server-owned Session state. */
public final class AuthenticationLifetime {
    private AuthenticationLifetime() {}
    public static Instant jwt(Instant now,Instant issuedAt,Instant signedExpiresAt) {
        Objects.requireNonNull(now);Objects.requireNonNull(issuedAt);Objects.requireNonNull(signedExpiresAt);
        if(issuedAt.isAfter(now)||!signedExpiresAt.isAfter(issuedAt)||!signedExpiresAt.isAfter(now))throw invalid();
        return signedExpiresAt;
    }
    public static Instant session(Instant now,Instant originalAuthenticatedAt,Instant serverLastAccessedAt,
            int serverMaxInactiveSeconds,Instant originalAbsoluteExpiresAt) {
        Objects.requireNonNull(now);Objects.requireNonNull(originalAuthenticatedAt);
        Objects.requireNonNull(serverLastAccessedAt);Objects.requireNonNull(originalAbsoluteExpiresAt);
        if(serverMaxInactiveSeconds<=0||originalAuthenticatedAt.isAfter(now)||serverLastAccessedAt.isAfter(now)
                ||!originalAbsoluteExpiresAt.isAfter(originalAuthenticatedAt))throw invalid();
        Instant idleDeadline;
        try{Instant idleBase=serverLastAccessedAt.isAfter(originalAuthenticatedAt)?serverLastAccessedAt:originalAuthenticatedAt;idleDeadline=idleBase.plusSeconds(serverMaxInactiveSeconds);}catch(java.time.DateTimeException|ArithmeticException failure){throw invalid();}
        Instant deadline=idleDeadline.isBefore(originalAbsoluteExpiresAt)?idleDeadline:originalAbsoluteExpiresAt;
        if(!deadline.isAfter(now))throw invalid();
        return deadline;
    }
    private static IllegalArgumentException invalid(){return new IllegalArgumentException("Finite original authenticated transport lifetime required");}
}
