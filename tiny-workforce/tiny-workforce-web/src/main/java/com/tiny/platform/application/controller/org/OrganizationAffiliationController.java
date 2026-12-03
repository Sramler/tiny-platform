package com.tiny.platform.application.controller.org;
import com.tiny.platform.workforce.application.pbac.OrganizationAffiliations;
import java.util.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
@RestController
@RequestMapping("/sys/organization-affiliations")
public final class OrganizationAffiliationController {
    private final OrganizationAffiliations affiliations;
    public OrganizationAffiliationController(OrganizationAffiliations affiliations){this.affiliations=affiliations;}
    @GetMapping("/unit/{unitId}") public ResponseEntity<List<OrganizationAffiliations.View>> byUnit(@PathVariable long unitId){return ResponseEntity.ok().header("Cache-Control","no-store").body(affiliations.byUnit(unitId));}
    @GetMapping("/user/{userId}") public ResponseEntity<List<OrganizationAffiliations.View>> byUser(@PathVariable long userId){return ResponseEntity.ok().header("Cache-Control","no-store").body(affiliations.byUser(userId));}
    @PutMapping("/user/{userId}/unit/{unitId}") public ResponseEntity<OrganizationAffiliations.View> write(@PathVariable long userId,@PathVariable long unitId,@RequestBody Map<String,Object> command){return ResponseEntity.ok().header("Cache-Control","no-store").body(affiliations.write(userId,unitId,OrganizationAffiliations.Command.parse(command)));}
}
