package com.tiny.platform.application.controller.audit;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.tiny.platform.application.token.PbacTokenInspectionService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
@RestController
@RequestMapping("/sys/platform/token-debug")
public class PlatformTokenDebugController {
    private final PbacTokenInspectionService inspection;
    public PlatformTokenDebugController(PbacTokenInspectionService inspection){this.inspection=inspection;}
    @PostMapping("/decode")
    public ResponseEntity<PbacTokenInspectionService.Response> decode(@RequestBody TokenDecodeRequest request) {
        return ResponseEntity.ok(inspection.inspect(request.token()));
    }
    public record TokenDecodeRequest(String token) {
        @JsonAnySetter public void unknown(String name,Object value){throw new IllegalArgumentException("Unsupported token diagnostic attribute");}
    }
    @ExceptionHandler(IllegalArgumentException.class)
    public org.springframework.http.ProblemDetail invalidCommand(IllegalArgumentException error) {
        return org.springframework.http.ProblemDetail.forStatusAndDetail(org.springframework.http.HttpStatus.BAD_REQUEST,"请求参数无效");
    }

}
