package com.tiny.platform.application.controller.user;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.tiny.platform.identityaccess.application.port.NativeTotpCommands;
import com.tiny.platform.core.oauth.security.PermissionVersionService;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import java.util.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
/** Native owner control plane; factor verification does not grant enrollment management. */
@RestController
public final class NativeTotpController {
    private final NativeTotpCommands commands;private final PermissionVersionService versions;
    public NativeTotpController(NativeTotpCommands commands,PermissionVersionService versions){this.commands=Objects.requireNonNull(commands);this.versions=Objects.requireNonNull(versions);}
    public record Setup(@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) String commandId,@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) String expectedCredentialGeneration,@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) String expectedEnrollmentId,@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) String expectedEnrollmentRevision) { @JsonAnySetter public void unknown(String field,Object value){throw invalid();}  }
    public record Activate(@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) String commandId,@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) String expectedEnrollmentRevision,@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) String expectedCredentialGeneration,@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) String totpCode) { @JsonAnySetter public void unknown(String field,Object value){throw invalid();} @Override public String toString(){return "Activate[private=REDACTED]";} }
    public record Revoke(@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) String commandId,@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) String expectedCredentialId,@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) String expectedCredentialGeneration,@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityBooleanDeserializer.class) Boolean confirmAccountRevocation) { @JsonAnySetter public void unknown(String field,Object value){throw invalid();}  }
    @GetMapping("/self/identity/totp") public ResponseEntity<Map<String,Object>> read(){NativeIdentityController.validateOriginalContext();var view=commands.read();var body=context();body.put("credential",view.credential());body.put("enrollment",view.enrollment());return response(body);}
    @PostMapping("/self/identity/totp/enrollments") public ResponseEntity<Map<String,Object>> setup(@RequestBody Setup request){NativeIdentityController.validateOriginalContext();
        var view=commands.setup(new NativeTotpCommands.Setup(uuid(request.commandId()),revision(request.expectedCredentialGeneration(),true),request.expectedEnrollmentId()==null?null:uuid(request.expectedEnrollmentId()).toString(),revision(request.expectedEnrollmentRevision(),true)));
        var body=context();body.put("view",view.view());body.put("otpauthUri",view.otpauthUri());return response(body);
    }
    @PostMapping("/self/identity/totp/enrollments/{enrollmentId}/activate") public ResponseEntity<Map<String,Object>> activate(@PathVariable("enrollmentId") String enrollmentId,@RequestBody Activate request){NativeIdentityController.validateOriginalContext();
        if(request.totpCode()==null||!request.totpCode().matches("[0-9]{6}"))throw invalid();
        commands.activate(new NativeTotpCommands.Activate(uuid(request.commandId()),uuid(enrollmentId).toString(),revision(request.expectedEnrollmentRevision(),false),revision(request.expectedCredentialGeneration(),true),request.totpCode()));
        var body=context();body.put("requiresRelogin",true);return response(body);
    }
    @PostMapping("/self/identity/totp/revoke") public ResponseEntity<Map<String,Object>> revoke(@RequestBody Revoke request){NativeIdentityController.validateOriginalContext();
        if(request.confirmAccountRevocation()==null)throw invalid();
        commands.revoke(new NativeTotpCommands.Revoke(uuid(request.commandId()),revision(request.expectedCredentialId(),false),revision(request.expectedCredentialGeneration(),false),request.confirmAccountRevocation()));
        var body=context();body.put("requiresRelogin",true);return response(body);
    }
    @ExceptionHandler(NativeTotpCommands.EnrollmentCodeRejected.class)
    public ResponseEntity<Map<String,Object>> enrollmentCodeRejected(NativeTotpCommands.EnrollmentCodeRejected failure){
        return ResponseEntity.status(422).cacheControl(CacheControl.noStore()).body(Map.of("code","TOTP_ENROLLMENT_CODE_REJECTED","message",failure.getMessage()));
    }
    private Map<String,Object> context(){Long actor=NativeIdentityController.validateOriginalContext();String scope=TenantContext.getActiveScopeType();Long tenant=TenantContext.getActiveTenantId();
        String version=versions.resolvePermissionsVersion(actor,tenant,scope,TenantContext.getActiveScopeId());if(version==null||version.isBlank())throw invalid();
        var body=new LinkedHashMap<String,Object>();body.put("subjectId",actor.toString());body.put("scopeType",scope);body.put("tenantId",tenant==null?null:tenant.toString());body.put("permissionsVersion",version);return body;
    }
    private static ResponseEntity<Map<String,Object>> response(Map<String,Object> body){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);}
    private static String revision(String value,boolean zero){if(value==null||!value.matches(zero?"0|[1-9][0-9]{0,18}":"[1-9][0-9]{0,18}"))throw invalid();try{Long.parseLong(value);}catch(NumberFormatException failure){throw invalid();}return value;}
    private static UUID uuid(String value){if(value==null||!value.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"))throw invalid();return UUID.fromString(value);}
    private static IllegalArgumentException invalid(){return new IllegalArgumentException("Strict native TOTP command required");}
}
