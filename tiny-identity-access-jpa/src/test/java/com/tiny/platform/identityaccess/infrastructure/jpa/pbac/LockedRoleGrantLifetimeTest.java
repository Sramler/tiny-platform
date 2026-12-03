package com.tiny.platform.identityaccess.infrastructure.jpa.pbac;

import com.tiny.platform.identityaccess.application.port.PlatformRoleGrantReader;
import com.tiny.platform.identityaccess.application.port.TenantRoleGrantReader;
import java.time.*;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LockedRoleGrantLifetimeTest {
    final Instant observed=Instant.parse("2026-10-16T00:00:00Z");
    // Lifetime checks must not open a connection; no database is configured here.
    final DataSource source=new org.springframework.jdbc.datasource.DriverManagerDataSource();
    PlatformRoleGrantReader.GrantView platform(long id,long seconds) {
        return new PlatformRoleGrantReader.GrantView(id,1,1,"access:role:read",observed.minusSeconds(10),observed.plusSeconds(seconds),id,"{}");
    }
    TenantRoleGrantReader.GrantView tenant(long id,long seconds) {
        return new TenantRoleGrantReader.GrantView(1,1,1,id,1,1,"access:role:read",observed.minusSeconds(10),observed.plusSeconds(seconds),id,"{}");
    }
    @Test void platformAllowsSlowValidWorkButRejectsEarliestRealExpiryAndClockRollback() {
        var proof=JdbcPlatformRoleGrantFence.capture(List.of(platform(1,60),platform(2,30)),observed);
        assertEquals(observed.plusSeconds(30),proof.validUntil());
        assertDoesNotThrow(()->platformFence(2).requireFresh(proof));
        assertDoesNotThrow(()->platformFence(29).requireFresh(proof));
        assertThrows(JdbcPlatformRoleGrantFence.SourceRejected.class,()->platformFence(30).requireFresh(proof));
        assertThrows(JdbcPlatformRoleGrantFence.SourceRejected.class,()->platformFence(-1).requireFresh(proof));
    }
    @Test void tenantAllowsSlowValidWorkButRejectsEarliestRealExpiryAndClockRollback() {
        var proof=JdbcTenantRoleGrantFence.capture(List.of(tenant(1,60),tenant(2,30)),observed);
        assertEquals(observed.plusSeconds(30),proof.validUntil());
        assertDoesNotThrow(()->tenantFence(2).requireFresh(proof));
        assertDoesNotThrow(()->tenantFence(29).requireFresh(proof));
        assertThrows(JdbcTenantRoleGrantFence.SourceRejected.class,()->tenantFence(30).requireFresh(proof));
        assertThrows(JdbcTenantRoleGrantFence.SourceRejected.class,()->tenantFence(-1).requireFresh(proof));
    }
    @Test void absentSourceCannotAcquireAnUnlimitedLifetime() {
        assertThrows(JdbcPlatformRoleGrantFence.SourceRejected.class,()->JdbcPlatformRoleGrantFence.capture(List.of(),observed));
        assertThrows(JdbcTenantRoleGrantFence.SourceRejected.class,()->JdbcTenantRoleGrantFence.capture(List.of(),observed));
    }
    JdbcPlatformRoleGrantFence platformFence(long seconds) { return new JdbcPlatformRoleGrantFence(source,ZoneOffset.UTC,Clock.fixed(observed.plusSeconds(seconds),ZoneOffset.UTC)); }
    JdbcTenantRoleGrantFence tenantFence(long seconds) { return new JdbcTenantRoleGrantFence(source,ZoneOffset.UTC,Clock.fixed(observed.plusSeconds(seconds),ZoneOffset.UTC)); }
}
