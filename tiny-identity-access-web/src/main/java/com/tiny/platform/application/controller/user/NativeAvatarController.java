package com.tiny.platform.application.controller.user;
import com.tiny.platform.identityaccess.application.port.NativeAvatarCommands;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.*;
import java.time.*;
import java.util.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/** Scope-owned native images. No raw global avatar service, public cache or unbounded blocking output. */
@RestController
@RequestMapping("/sys/users")
public final class NativeAvatarController {
    private final NativeAvatarCommands commands;private final Clock clock;
    public NativeAvatarController(NativeAvatarCommands commands,Clock clock){this.commands=Objects.requireNonNull(commands);this.clock=Objects.requireNonNull(clock);}
    @ModelAttribute public void privateResponse(HttpServletResponse response){response.setHeader("Cache-Control","private, no-store");response.setHeader("Vary","Cookie, Authorization");}
    @PostMapping("/current/avatar/prepare")
    public NativeAvatarCommands.Prepared prepareUpload(@RequestParam("commandId") String commandId,@RequestParam("expectedRevision") String expectedRevision,@RequestParam("expectedActorId") String actor,@RequestParam("expectedScopeType") String scope,@RequestParam(value="expectedScopeId",required=false) String scopeId,@RequestParam("file") MultipartFile file,HttpServletRequest request)throws IOException {
        exact(request,Set.of("commandId","expectedRevision","expectedActorId","expectedScopeType","expectedScopeId"));return commands.prepareUpload(new NativeAvatarCommands.PrepareUpload(uuid(commandId),expectedRevision,new NativeAvatarCommands.Expected(actor,scope,scopeId),Objects.requireNonNull(file.getContentType()),bytes(file)));
    }
    @PostMapping("/current/avatar")
    public Map<String,Object> upload(@RequestParam("commandId") String commandId,@RequestParam("previewId") String previewId,@RequestParam("file") MultipartFile file,HttpServletRequest request)throws IOException {
        exact(request,Set.of("commandId","previewId"));return summary(commands.uploadOwn(new NativeAvatarCommands.Upload(uuid(commandId),uuid(previewId),Objects.requireNonNull(file.getContentType()),bytes(file))));
    }
    public record PrepareDelete(@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) String commandId,@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) String expectedRevision,@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) String expectedActorId,@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) String expectedScopeType,@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) String expectedScopeId){@com.fasterxml.jackson.annotation.JsonAnySetter public void unknown(String field,Object value){throw new IllegalArgumentException("Unknown avatar preparation field");}}
    public record Delete(@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) String commandId,@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) String previewId){public Delete{Objects.requireNonNull(commandId);Objects.requireNonNull(previewId);}@com.fasterxml.jackson.annotation.JsonAnySetter public void unknown(String field,Object value){throw new IllegalArgumentException("Unknown avatar command field");}}
    @PostMapping("/current/avatar/delete-prepare")
    public NativeAvatarCommands.Prepared prepareDelete(@RequestBody PrepareDelete command){return commands.prepareDelete(new NativeAvatarCommands.PrepareDelete(uuid(command.commandId()),command.expectedRevision(),new NativeAvatarCommands.Expected(command.expectedActorId(),command.expectedScopeType(),command.expectedScopeId())));}
    @DeleteMapping("/current/avatar")
    public Map<String,Object> delete(@RequestBody Delete command){return summary(commands.deleteOwn(new NativeAvatarCommands.Delete(uuid(command.commandId()),uuid(command.previewId()))));}
    private static void exact(HttpServletRequest request,Set<String> allowed){if(!allowed.containsAll(request.getParameterMap().keySet())||request.getParameterMap().values().stream().anyMatch(value->value.length!=1))throw new IllegalArgumentException("Only exact avatar fields accepted");if(!(request instanceof org.springframework.web.multipart.MultipartHttpServletRequest multipart)||!multipart.getMultiFileMap().keySet().equals(Set.of("file"))||multipart.getMultiFileMap().get("file").size()!=1)throw new IllegalArgumentException("One exact bounded avatar file required");}
    private static byte[] bytes(MultipartFile file)throws IOException{if(file.isEmpty()||file.getSize()>1048576)throw new IllegalArgumentException("Bounded avatar required");try(var input=file.getInputStream()){byte[] bytes=input.readNBytes(1048577);if(bytes.length>1048576)throw new IllegalArgumentException("Avatar input budget exceeded");return bytes;}}
    @GetMapping("/current/avatar")
    public void readOwn(HttpServletRequest request,HttpServletResponse response)throws IOException {write(commands.readOwn(),request,response);}
    @GetMapping("/{id}/avatar")
    public void read(@PathVariable("id") long id,HttpServletRequest request,HttpServletResponse response)throws IOException {write(commands.readScoped(id),request,response);}
    private void write(NativeAvatarCommands.View view,HttpServletRequest request,HttpServletResponse response)throws IOException {
        // Owner PDP already committed; cache validation happens only after current authority and object facts.
        response.setHeader("Cache-Control","no-store, private");response.setHeader("Vary","Cookie, Authorization");response.setHeader("X-Avatar-Revision",view.revision());response.setHeader("X-Avatar-User-Id",view.userId());
        response.setHeader("X-Avatar-Profile-Revision",view.profileRevision());response.setHeader("X-Avatar-Scope",view.scopeType()+":"+Objects.toString(view.scopeId(),"PLATFORM"));
        if(!clock.instant().isBefore(view.authorityUntil())){commands.closeOutput(view.outputLeaseId());throw new org.springframework.security.access.AccessDeniedException("Avatar output authority expired");}
        if(!view.present()){response.setStatus(204);return;}
        commands.checkpointOutput(view.outputLeaseId());
        String etag='"'+view.scopeType()+":"+Objects.toString(view.scopeId(),"PLATFORM")+":"+view.userId()+":"+view.profileRevision()+":"+view.revision()+":"+view.contentSha256()+'"';response.setHeader("ETag",etag);
        if(etag.equals(request.getHeader("If-None-Match"))){commands.closeOutput(view.outputLeaseId());response.setStatus(304);return;}
        if(!request.isAsyncSupported()){commands.closeOutput(view.outputLeaseId());throw new IllegalStateException("Bounded nonblocking avatar output requires servlet async support");}
        response.setContentType(view.contentType());response.setContentLengthLong(view.size());byte[] bytes=view.content();var async=request.startAsync(request,response);
        long timeout=Duration.between(clock.instant(),view.authorityUntil()).toMillis();if(timeout<1){commands.closeOutput(view.outputLeaseId());async.complete();return;}async.setTimeout(Math.min(5000,timeout));
        var output=response.getOutputStream();var done=new java.util.concurrent.atomic.AtomicBoolean();
        async.addListener(new AsyncListener(){public void onComplete(AsyncEvent e){if(done.compareAndSet(false,true))commands.closeOutput(view.outputLeaseId());}public void onTimeout(AsyncEvent e){finish();}public void onError(AsyncEvent e){finish();}public void onStartAsync(AsyncEvent e){}private void finish(){if(done.compareAndSet(false,true)){commands.closeOutput(view.outputLeaseId());async.complete();}}});
        output.setWriteListener(new WriteListener(){int offset;public void onWritePossible()throws IOException {try{while(!done.get()&&output.isReady()&&offset<bytes.length){if(!clock.instant().isBefore(view.authorityUntil())){complete();return;}var currentUntil=commands.checkpointOutput(view.outputLeaseId());if(!clock.instant().isBefore(currentUntil)||!clock.instant().isBefore(view.authorityUntil())){complete();return;}int count=Math.min(8192,bytes.length-offset);output.write(bytes,offset,count);offset+=count;}if(offset==bytes.length)complete();}catch(IOException|RuntimeException failure){complete();throw failure;}}public void onError(Throwable failure){complete();}private void complete(){if(done.compareAndSet(false,true)){commands.closeOutput(view.outputLeaseId());async.complete();}}});
    }
    private static UUID uuid(String value){if(value==null||!value.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"))throw new IllegalArgumentException("Canonical command UUID required");return UUID.fromString(value);}
    private static Map<String,Object> summary(NativeAvatarCommands.View v){return Map.of("success",true,"present",v.present(),"revision",v.revision(),"profileRevision",v.profileRevision(),"scopeType",v.scopeType(),"scopeId",Objects.toString(v.scopeId(),"PLATFORM"),"userId",v.userId());}
}
