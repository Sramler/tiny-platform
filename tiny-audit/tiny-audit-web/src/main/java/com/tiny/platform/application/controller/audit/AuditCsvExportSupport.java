package com.tiny.platform.application.controller.audit;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.stream.Collectors;

final class AuditCsvExportSupport {

    static final int EXPORT_MAX_ROWS = 10_000;
    private static final DateTimeFormatter FILE_NAME_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss");
    static final MediaType CSV_MEDIA_TYPE = new MediaType("text", "csv", StandardCharsets.UTF_8);

    private AuditCsvExportSupport() {
    }

    static String buildAttachmentHeader(String prefix) {
        String filename = prefix + "-" + LocalDateTime.now().format(FILE_NAME_FORMATTER) + ".csv";
        return ContentDisposition.attachment()
            .filename(filename, StandardCharsets.UTF_8)
            .build()
            .toString();
    }

    static void writeBom(Writer writer) throws IOException {
        writer.write('\uFEFF');
    }

    static void writeRow(Writer writer, Object... values) throws IOException {
        writer.write(Arrays.stream(values)
            .map(AuditCsvExportSupport::escape)
            .collect(Collectors.joining(",")));
        writer.write(System.lineSeparator());
    }

    static byte[] authorizationBytes(java.util.List<com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditQueries.Entry> rows) {
        if(rows.size()>EXPORT_MAX_ROWS)throw new com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditQueries.BudgetExceeded("Audit export row budget exceeded");
        var bytes=new java.io.ByteArrayOutputStream();
        java.io.OutputStream limited=new java.io.OutputStream(){
            @Override public void write(int value){if(bytes.size()>=16*1024*1024)throw new com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditQueries.BudgetExceeded("Audit response byte budget exceeded");bytes.write(value);}
            @Override public void write(byte[] value,int offset,int length){if((long)bytes.size()+length>16*1024*1024)throw new com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditQueries.BudgetExceeded("Audit response byte budget exceeded");bytes.write(value,offset,length);}
        };
        try(var writer=new java.io.BufferedWriter(new java.io.OutputStreamWriter(limited,StandardCharsets.UTF_8))) {
            writeBom(writer);writeRow(writer,"ID","TenantId","EventType","ActorUserId","TargetUserId","ScopeType","ScopeId","RoleId","Module","ResourcePermission","Result","ResultReason","IpAddress","CreatedAt","EventDetail");
            for(var row:rows)writeRow(writer,row.id(),row.tenantId(),row.eventType(),row.actorUserId(),row.targetUserId(),row.scopeType(),row.scopeId(),row.roleId(),row.module(),row.resourcePermission(),row.result(),row.resultReason(),row.ipAddress(),row.createdAt(),row.eventDetail());
        }catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
        return bytes.toByteArray();
    }

    static byte[] authenticationBytes(java.util.List<com.tiny.platform.infrastructure.auth.audit.service.AuthenticationAuditQueries.Entry> rows) {
        if(rows.size()>EXPORT_MAX_ROWS)throw new com.tiny.platform.infrastructure.auth.audit.service.AuthenticationAuditQueries.BudgetExceeded("Audit export row budget exceeded");
        var bytes=new java.io.ByteArrayOutputStream();
        java.io.OutputStream limited=new java.io.OutputStream(){
            @Override public void write(int value){if(bytes.size()>=16*1024*1024)throw new com.tiny.platform.infrastructure.auth.audit.service.AuthenticationAuditQueries.BudgetExceeded("Audit response byte budget exceeded");bytes.write(value);}
            @Override public void write(byte[] value,int offset,int length){if((long)bytes.size()+length>16*1024*1024)throw new com.tiny.platform.infrastructure.auth.audit.service.AuthenticationAuditQueries.BudgetExceeded("Audit response byte budget exceeded");bytes.write(value,offset,length);}
        };
        try(var writer=new java.io.BufferedWriter(new java.io.OutputStreamWriter(limited,StandardCharsets.UTF_8))) {
            writeBom(writer);writeRow(writer,"ID","TenantId","UserId","Username","EventType","Success","AuthenticationProvider","AuthenticationFactor","IpAddress","UserAgent","SessionReference","TokenId","TenantResolutionCode","TenantResolutionSource","CreatedAt");
            for(var row:rows)writeRow(writer,row.id(),row.tenantId(),row.userId(),row.username(),row.eventType(),row.success(),row.authenticationProvider(),row.authenticationFactor(),row.ipAddress(),row.userAgent(),row.sessionReference(),row.tokenId(),row.tenantResolutionCode(),row.tenantResolutionSource(),row.createdAt());
        }catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
        return bytes.toByteArray();
    }

    private static String escape(Object value) {
        if (value == null) {
            return "\"\"";
        }
        String raw=value.toString();
        if(value instanceof CharSequence) {
            String leading=raw.stripLeading();
            if(!leading.isEmpty() && "=+-@".indexOf(leading.charAt(0))>=0 || raw.startsWith("\t") || raw.startsWith("\r") || raw.startsWith("\n"))raw="'"+raw;
        }
        String normalized = raw.replace("\"", "\"\"");
        return "\"" + normalized + "\"";
    }
}
