package com.tiny.platform.application.controller.org;
import com.tiny.platform.workforce.application.pbac.OrganizationCommands;
import java.util.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
/** The historical /sys/org master writes are retired; all definitions use explicit native commands. */
@RestController
@RequestMapping("/sys/organization-commands")
public final class OrganizationController {
    private final OrganizationCommands commands;
    public OrganizationController(OrganizationCommands commands){this.commands=Objects.requireNonNull(commands);}
    @GetMapping("/{id}") public ResponseEntity<OrganizationCommands.View> read(@PathVariable long id){return response(commands.read(id));}
    @PostMapping public ResponseEntity<OrganizationCommands.View> create(@RequestBody Map<String,Object> body){return response(commands.create(command(body)));}
    @PutMapping("/{id}") public ResponseEntity<OrganizationCommands.View> update(@PathVariable long id,@RequestBody Map<String,Object> body){return response(commands.update(id,command(body)));}
    @DeleteMapping("/{id}") public ResponseEntity<Void> delete(@PathVariable long id,@RequestBody Map<String,Object> body){if(!body.keySet().equals(Set.of("commandId","expectedRevision")))throw new IllegalArgumentException("Exact delete command required");commands.delete(id,new OrganizationCommands.Delete(uuid(body.get("commandId")),text(body.get("expectedRevision"))));return ResponseEntity.noContent().header("Cache-Control","no-store").build();}
    private static OrganizationCommands.Command command(Map<String,Object> body){if(!body.keySet().equals(Set.of("commandId","expectedRevision","definition")))throw new IllegalArgumentException("Exact complete definition command required");if(!(body.get("definition") instanceof Map<?,?> definition)||!definition.keySet().equals(Set.of("unitType","code","name","parentId","sortOrder","status")))throw new IllegalArgumentException("Exact full definition fields required");Object rawSort=definition.get("sortOrder"),rawParent=definition.get("parentId");if(!(rawSort instanceof Number number)||!number.toString().matches("-?(0|[1-9][0-9]{0,6})")||(rawParent!=null&&!(rawParent instanceof String)))throw new IllegalArgumentException("Canonical sort and parent identity required");var value=new OrganizationCommands.Definition(text(definition.get("unitType")),text(definition.get("code")),text(definition.get("name")),(String)rawParent,Integer.parseInt(number.toString()),text(definition.get("status")));return new OrganizationCommands.Command(uuid(body.get("commandId")),text(body.get("expectedRevision")),value);}
    private static String text(Object value){if(!(value instanceof String text))throw new IllegalArgumentException("Explicit text fields required");return text;}
    private static UUID uuid(Object value){String text=text(value);UUID id=UUID.fromString(text);if(!id.toString().equals(text))throw new IllegalArgumentException("Canonical UUID required");return id;}
    private static <T>ResponseEntity<T> response(T value){return ResponseEntity.ok().header("Cache-Control","no-store").body(value);}
}
