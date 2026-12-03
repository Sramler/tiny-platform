package com.tiny.platform.application.controller.resource;

import com.tiny.platform.accesscontrol.application.pbac.OperationVerification;
import com.tiny.platform.accesscontrol.spring.pbac.NativeOperationVerification;
import jakarta.servlet.http.HttpSession;
import java.util.*;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** Account self verification protocol, separate from login MFA. CSRF and native original admission remain mandatory. */
@RestController
@RequestMapping("/self/security/operation-verification")
public final class OperationVerificationController {
    private final NativeOperationVerification service;
    public OperationVerificationController(NativeOperationVerification service){this.service=service;}
    public record Command(String nonce,OperationVerification.Method method,String secret){@Override public String toString(){return "OperationVerificationCommand[REDACTED]";}}
    @GetMapping public ResponseEntity<NativeOperationVerification.Challenge> challenge(@RequestParam String action,HttpSession session){
        var challenge=service.challenge(action,(key,value)->save(session,key,value));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(challenge);
    }
    @DeleteMapping public ResponseEntity<Void> cancel(@RequestParam String nonce,HttpSession session){service.cancel(nonce);take(session,"challenge:"+nonce);return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();}
    @PostMapping public ResponseEntity<Map<String,Object>> verify(@RequestBody Command command,HttpSession session){
        if(command.nonce()==null||!command.nonce().matches("[0-9a-f-]{36}"))throw new IllegalArgumentException("Challenge nonce required");
        Object pending=take(session,"challenge:"+command.nonce());
        if(!(pending instanceof NativeOperationVerification.Pending challenge))throw new org.springframework.security.access.AccessDeniedException("Current single-use challenge required");
        NativeOperationVerification.Receipt receipt;
        try{receipt=service.verify(challenge,command.nonce(),command.method(),command.secret());}finally{service.cancel(command.nonce());}
        save(session,NativeOperationVerification.key(receipt.action()),receipt);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("verified",true,"manualResubmitRequired",true));
    }
    @ExceptionHandler({com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected.class,org.springframework.security.access.AccessDeniedException.class})
    public ResponseEntity<?> rejected(RuntimeException failure){return ResponseEntity.status(403).cacheControl(CacheControl.noStore()).body(Map.of("code","OPERATION_VERIFICATION_FAILED","message","验证失败或当前验证请求已失效，请重新发起验证"));}
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<?> invalid(IllegalArgumentException failure){return ResponseEntity.badRequest().cacheControl(CacheControl.noStore()).body(Map.of("code","OPERATION_VERIFICATION_INVALID","message",failure.getMessage()));}
    static synchronized void save(HttpSession session,String key,Object value){var values=values(session);if(values.size()>=16&&!values.containsKey(key))values.remove(values.keySet().iterator().next());values.put(key,value);session.setAttribute(NativeOperationVerification.SESSION_KEY,values);}
    static synchronized Object take(HttpSession session,String key){var values=values(session);var value=values.remove(key);session.setAttribute(NativeOperationVerification.SESSION_KEY,values);return value;}
    private static LinkedHashMap<String,Object> values(HttpSession session){var result=new LinkedHashMap<String,Object>();Object old=session.getAttribute(NativeOperationVerification.SESSION_KEY);if(old instanceof Map<?,?> map)map.forEach((key,value)->{if(key instanceof String text)result.put(text,value);});return result;}
}
