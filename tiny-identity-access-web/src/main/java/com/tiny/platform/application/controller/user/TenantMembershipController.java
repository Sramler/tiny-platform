package com.tiny.platform.application.controller.user;
import com.tiny.platform.infrastructure.auth.user.pbac.JdbcTenantMembershipOperations;
import com.tiny.platform.infrastructure.auth.user.pbac.JdbcTenantMembershipQueries;
import java.util.Map;
import java.util.Set;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
/** Independent tenant relationship control; never forwards to global UserService mutations. */
@RestController
@RequestMapping("/sys/tenant-memberships")
public final class TenantMembershipController {
    private final JdbcTenantMembershipOperations operations;
    private final com.tiny.platform.infrastructure.auth.user.pbac.JdbcTenantMembershipQueries queries;
    public TenantMembershipController(JdbcTenantMembershipOperations operations,com.tiny.platform.infrastructure.auth.user.pbac.JdbcTenantMembershipQueries queries){this.operations=operations;this.queries=queries;}
    @GetMapping public ResponseEntity<com.tiny.platform.infrastructure.auth.user.pbac.JdbcTenantMembershipQueries.Page> list(@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(queries.list(page,size));}

    @ExceptionHandler(JdbcTenantMembershipQueries.InvalidPage.class)
    public ResponseEntity<Map<String, String>> invalidPage() {
        return ResponseEntity.badRequest().cacheControl(CacheControl.noStore())
                .body(Map.of("error", "invalid_membership_page"));
    }
    @PostMapping("/join")
    public ResponseEntity<JdbcTenantMembershipOperations.View> join(@RequestBody Map<String,Object> body) {
        if (body == null || !body.keySet().equals(Set.of("userId"))
                || !(body.get("userId") instanceof String id) || !id.matches("[1-9][0-9]{0,18}")) {
            throw new InvalidJoin();
        }
        long user;
        try {
            user = Long.parseLong(id);
        } catch (NumberFormatException invalid) {
            throw new InvalidJoin();
        }
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(operations.join(user));
    }
    @PostMapping("/invitations")
    public ResponseEntity<JdbcTenantMembershipOperations.Invitation> invite(@RequestBody Map<String,Object> body) {
        if (body == null || !body.keySet().equals(Set.of("userId", "expiresAt"))
                || !(body.get("userId") instanceof String id) || !id.matches("[1-9][0-9]{0,18}")
                || !(body.get("expiresAt") instanceof String deadline) || deadline.length() > 32) {
            throw new InvalidInvitation();
        }
        try {
            return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(operations.invite(Long.parseLong(id), java.time.Instant.parse(deadline)));
        } catch (IllegalArgumentException | java.time.format.DateTimeParseException invalid) {
            throw new InvalidInvitation();
        }
    }

    @PostMapping("/invitations/accept")
    public ResponseEntity<JdbcTenantMembershipOperations.View> acceptInvitation(@RequestBody Map<String,Object> body) {
        if (body == null || !body.keySet().equals(Set.of("invitationId"))
                || !(body.get("invitationId") instanceof String id)
                || !id.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")) {
            throw new InvalidInvitation();
        }
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
            .body(operations.acceptInvitation(java.util.UUID.fromString(id)));
    }

    private static final class InvalidInvitation extends RuntimeException {}

    @ExceptionHandler(InvalidInvitation.class)
    public ResponseEntity<Map<String,String>> invalidInvitation() {
        return ResponseEntity.badRequest().cacheControl(CacheControl.noStore()).body(Map.of("error", "invalid_membership_invitation"));
    }
    @GetMapping("/{id}") public ResponseEntity<JdbcTenantMembershipOperations.View> read(@PathVariable long id){return response(operations.read(id));}
    @PostMapping("/{id}/suspend") public ResponseEntity<JdbcTenantMembershipOperations.View> suspend(@PathVariable long id,@RequestBody Map<String,Object> body){return change(id,"suspend",body);}
    @PostMapping("/{id}/resume") public ResponseEntity<JdbcTenantMembershipOperations.View> resume(@PathVariable long id,@RequestBody Map<String,Object> body){return change(id,"resume",body);}
    @PostMapping("/{id}/remove") public ResponseEntity<JdbcTenantMembershipOperations.View> remove(@PathVariable long id,@RequestBody Map<String,Object> body){return change(id,"remove",body);}
    @PostMapping("/batch/suspend") public ResponseEntity<java.util.List<JdbcTenantMembershipOperations.View>> suspendMany(@RequestBody Map<String,Object> body){return batch("suspend",body);}
    @PostMapping("/batch/resume") public ResponseEntity<java.util.List<JdbcTenantMembershipOperations.View>> resumeMany(@RequestBody Map<String,Object> body){return batch("resume",body);}
    @PostMapping("/batch/remove") public ResponseEntity<java.util.List<JdbcTenantMembershipOperations.View>> removeMany(@RequestBody Map<String,Object> body){return batch("remove",body);}
    private ResponseEntity<java.util.List<JdbcTenantMembershipOperations.View>> batch(String verb,Map<String,Object> body){
        if(body==null||!body.keySet().equals(Set.of("members"))||!(body.get("members") instanceof java.util.List<?> members)||members.isEmpty()||members.size()>50)throw new InvalidRevision();
        var selections=new java.util.ArrayList<JdbcTenantMembershipOperations.Selection>();var ids=new java.util.HashSet<String>();
        for(Object value:members){
            if(!(value instanceof Map<?,?> member)||!member.keySet().equals(Set.of("membershipId","expectedRevision"))||!(member.get("membershipId") instanceof String id)||!(member.get("expectedRevision") instanceof String revision)||!ids.add(id))throw new InvalidRevision();
            try{selections.add(new JdbcTenantMembershipOperations.Selection(id,revision));}catch(IllegalArgumentException invalid){throw new InvalidRevision();}
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(operations.changeMany(verb,selections));
    }
    private ResponseEntity<JdbcTenantMembershipOperations.View> change(long id,String verb,Map<String,Object> body){
        if(body==null||!body.keySet().equals(Set.of("expectedRevision"))||!(body.get("expectedRevision") instanceof String revision)||!revision.matches("0|[1-9][0-9]{0,18}"))throw new InvalidRevision();
        try{Long.parseLong(revision);}catch(NumberFormatException invalid){throw new InvalidRevision();}
        return response(operations.change(id,verb,revision));
    }
    private static ResponseEntity<JdbcTenantMembershipOperations.View> response(JdbcTenantMembershipOperations.View value){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);}
    private static final class InvalidJoin extends RuntimeException {}
    @ExceptionHandler(InvalidJoin.class)
    public ResponseEntity<Map<String,String>> invalidJoin() {
        return ResponseEntity.badRequest().cacheControl(CacheControl.noStore())
            .body(Map.of("error", "invalid_membership_join"));
    }
    private static final class InvalidRevision extends RuntimeException {}
    @ExceptionHandler(InvalidRevision.class) public ResponseEntity<Map<String,String>> invalid(){return ResponseEntity.badRequest().cacheControl(CacheControl.noStore()).body(Map.of("error","invalid_membership_revision"));}
}
