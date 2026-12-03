package com.tiny.platform.workflow.api;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class WorkflowBusinessInputTest {
    @Test void approvalCannotReplaceBusinessTargetOrServerDelegation() {
        assertThatThrownBy(()->WorkflowBusinessInput.requireApprovalFields(Map.of("decision","APPROVE","tenantId","2"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->WorkflowBusinessInput.requireApprovalFields(Map.of("tpBusinessDelegationId","invented"))).isInstanceOf(IllegalArgumentException.class);
        assertThatCode(()->WorkflowBusinessInput.requireApprovalFields(Map.of("decision","APPROVE","comment","reviewed"))).doesNotThrowAnyException();
    }
    @Test void canonicalInputNormalizesOrderAndNumbersWithoutIncludingServerProjection() {
        var first=new LinkedHashMap<String,Object>();first.put("z",List.of(Map.of("b",2,"a",1)));first.put("a",3.0);first.put("tpStartedBy","display-name");
        var second=Map.<String,Object>of("a",3,"z",List.of(Map.of("a",1.0,"b",2.0)));
        assertThat(WorkflowBusinessInput.submitted(first)).isEqualTo(WorkflowBusinessInput.submitted(second));
    }
    @Test void unknownServerPrefixCannotHideSubmittedBusinessFieldsFromHash(){
        assertThatThrownBy(()->WorkflowBusinessInput.submitted(Map.of("tpForgedTarget","tenant-2"))).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void originalInputRequiresEverySubmittedFieldAndIgnoresApprovalMetadata() {
        assertThatThrownBy(()->WorkflowBusinessInput.original(Map.of("requestId","r"),List.of("requestId","tenantId"))).isInstanceOf(IllegalArgumentException.class);
        assertThat(WorkflowBusinessInput.original(Map.of("requestId","r","decision","APPROVE"),List.of("requestId"))).containsExactlyEntriesOf(Map.of("requestId","r"));
        assertThatThrownBy(()->WorkflowBusinessInput.submitted(Map.of("amount",Double.NaN))).isInstanceOf(IllegalArgumentException.class);
    }
}
