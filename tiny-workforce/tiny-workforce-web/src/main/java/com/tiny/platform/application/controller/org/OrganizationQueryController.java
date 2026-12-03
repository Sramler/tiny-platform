package com.tiny.platform.application.controller.org;
import com.tiny.platform.workforce.application.pbac.OrganizationQueries;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
@RestController
@RequestMapping("/sys/org")
public class OrganizationQueryController {
    private final OrganizationQueries queries;
    public OrganizationQueryController(OrganizationQueries queries){this.queries=queries;}
    @GetMapping("/tree") public ResponseEntity<List<OrganizationQueries.View>> tree(){return ResponseEntity.ok().header("Cache-Control","no-store").body(queries.tree());}
    @GetMapping("/list") public ResponseEntity<List<OrganizationQueries.View>> list(){return ResponseEntity.ok().header("Cache-Control","no-store").body(queries.list());}
    @GetMapping("/{id}") public ResponseEntity<OrganizationQueries.View> read(@PathVariable long id){return ResponseEntity.ok().header("Cache-Control","no-store").body(queries.read(id));}
}
