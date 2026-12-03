package com.tiny.platform.application.controller.audit;
import com.tiny.platform.application.token.PbacTokenInspectionService;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class PlatformTokenDebugControllerTest {
    @Test void forwardsOnlyStrictDiagnosticRequestToFinalExecutor() throws Exception {
        var service=mock(PbacTokenInspectionService.class,withSettings().mockMaker(org.mockito.MockMakers.INLINE));
        var controller=new PlatformTokenDebugController(service);
        controller.decode(new PlatformTokenDebugController.TokenDecodeRequest("fixture"));verify(service).inspect("fixture");
        var mapper=new tools.jackson.databind.ObjectMapper();
        assertThrows(Exception.class,()->mapper.readValue("{\"token\":\"fixture\",\"claims\":{}}",PlatformTokenDebugController.TokenDecodeRequest.class));
        assertNull(controller.getClass().getDeclaredMethod("decode",PlatformTokenDebugController.TokenDecodeRequest.class).getAnnotation(org.springframework.security.access.prepost.PreAuthorize.class));
    }
    @Test void requestLogSanitizerMasksDiagnosticToken() {
        String body="{\"token\":\"fixture-sensitive-token\"}";
        String sanitized=com.tiny.platform.core.oauth.logging.HttpLogSanitizer.sanitizeBody(body,"application/json");
        assertFalse(sanitized.contains("fixture-sensitive-token"));
        assertTrue(sanitized.contains("***"));
    }

}
