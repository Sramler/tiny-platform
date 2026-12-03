package com.tiny.platform.numbering.starter;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.MultiGauge;
import io.micrometer.core.instrument.Tags;
import org.springframework.jdbc.core.simple.JdbcClient;
import java.util.List;

public final class NumberingOperationalMetrics {
    private final JdbcClient jdbc;
    private final MultiGauge gauge;
    public NumberingOperationalMetrics(JdbcClient jdbc, MeterRegistry registry){
        this.jdbc=jdbc; this.gauge=MultiGauge.builder("tiny.numbering.operational.items")
                .description("Numbering operational backlog and governance counts").register(registry);
    }
    public void refresh(){gauge.register(List.of(
            row("outbox_pending",count("SELECT COUNT(*) FROM numbering_outbox_event WHERE status IN ('PENDING','RETRY','PROCESSING')")),
            row("outbox_dead",count("SELECT COUNT(*) FROM numbering_outbox_event WHERE status='DEAD'")),
            row("expired_reservation_leases",count("SELECT COUNT(*) FROM numbering_reservation_expiry_lease WHERE lease_until < UTC_TIMESTAMP(6)")),
            row("regulatory_pending",count("SELECT COUNT(*) FROM numbering_regulatory_governance WHERE status='PENDING'")),
            row("regulatory_audit_tenants",count("SELECT COUNT(*) FROM numbering_regulatory_audit_head"))
    ),true);}
    private MultiGauge.Row<Number> row(String kind,long value){return MultiGauge.Row.of(Tags.of("kind",kind),value);}
    private long count(String sql){return jdbc.sql(sql).query(Long.class).single();}
}
