package com.tiny.platform.core.oauth.interceptor;
import com.tiny.platform.core.oauth.config.HttpRequestLoggingProperties;
import com.tiny.platform.core.oauth.filter.HttpRequestLoggingFilter;
import com.tiny.platform.core.oauth.model.HttpRequestLog;
import com.tiny.platform.core.oauth.service.HttpRequestLogService;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.*;
import org.springframework.web.util.ContentCachingRequestWrapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class OperationVerificationAuditRedactionTest {
    @Test void retainsOutcomeAuditButNeverPersistsVerificationBodyEvenWhenBodyLoggingIsEnabled()throws Exception {
        var properties=new HttpRequestLoggingProperties();properties.setEnabled(true);properties.setIncludeRequestBody(true);
        var service=mock(HttpRequestLogService.class);var identity=mock(HttpAuditIdentityResolver.class);when(identity.currentUserId()).thenReturn("1481");
        var raw=new MockHttpServletRequest("POST","/self/security/operation-verification");raw.setContentType("application/json");raw.setContent("{\"method\":\"PASSWORD\",\"secret\":\"not-a-real-password\"}".getBytes(StandardCharsets.UTF_8));
        raw.setAttribute(HttpRequestLoggingFilter.ATTR_START_TIME,System.currentTimeMillis());
        var request=new ContentCachingRequestWrapper(raw,4096);request.getInputStream().readAllBytes();
        new HttpRequestLoggingInterceptor(properties,service,identity).afterCompletion(request,new MockHttpServletResponse(),this,null);
        var captor=ArgumentCaptor.forClass(HttpRequestLog.class);verify(service).save(captor.capture());
        assertNull(captor.getValue().getRequestBody());assertEquals("1481",captor.getValue().getUserId());assertEquals(200,captor.getValue().getStatus());
    }
}
