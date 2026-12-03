package com.tiny.platform.accesscontrol.adapter.web.pbac;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.junit.jupiter.api.Assertions.*;
class NumberingRuleHttpBindingTest {
    @Test void mapsAllFourteenRoutesAndRejectsUnboundVariants() {
        String[][] routes={{"GET","","rule.list"},{"GET","/A/versions","rule.versions"},{"GET","/audit","audit.list"},{"POST","/drafts","rule.save"},{"POST","/structured-drafts","rule.save-structured"},{"GET","/A/versions/1/structured","rule.structured"},{"PUT","/A/versions/1/structured","rule.update-structured"},{"POST","/A/versions/1/copy-to-draft","rule.copy"},{"POST","/A/versions/1/preview","rule.preview"},{"POST","/A/versions/1/detailed-preview","rule.detailed-preview"},{"POST","/A/versions/1/publish","rule.publish"},{"POST","/A/versions/1/schedule-publication","rule.schedule"},{"DELETE","/A/versions/1","rule.delete"},{"POST","/A/versions/1/retire","rule.retire"}};
        for(var route:routes)assertEquals("numbering."+route[2],com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("NumberingRule").resolve(new MockHttpServletRequest(route[0],"/sys/numbering/rules"+route[1])).orElseThrow().executionPoint());
        for(String path:java.util.List.of("/A/versions/0/publish","/A/versions/01/publish","/A/versions/2147483648/publish","/A/versions/1/publish/","/A/versions/1/unknown"))assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("NumberingRule").resolve(new MockHttpServletRequest("POST","/sys/numbering/rules"+path)).isEmpty());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("NumberingRule").resolve(new MockHttpServletRequest("DELETE","/sys/numbering/rules/A/versions/1/structured")).isEmpty());
    }
}
