package com.tiny.platform.workflow.api;

import java.util.UUID;

/** Confirmation binds native engine revision, immutable definition, business revision and current server authority projection. */
public record WorkflowCancellationCommand(UUID commandId,String expectedDefinitionId,String expectedEngineRevision,
        String expectedRequestRevision,String expectedAuthorityStamp,String reason){
    public WorkflowCancellationCommand{
        java.util.Objects.requireNonNull(commandId);
        if(expectedDefinitionId==null||expectedDefinitionId.isBlank()||expectedDefinitionId.length()>255||!expectedDefinitionId.equals(expectedDefinitionId.strip())
                ||expectedEngineRevision==null||!expectedEngineRevision.matches("0|[1-9][0-9]{0,18}")
                ||expectedRequestRevision!=null&&!expectedRequestRevision.matches("0|[1-9][0-9]{0,18}")
                ||expectedAuthorityStamp==null||!expectedAuthorityStamp.matches("[a-f0-9]{64}")
                ||reason==null||reason.isBlank()||reason.length()>512||reason.codePoints().anyMatch(cp->cp<32))
            throw new IllegalArgumentException("Exact cancellation confirmation and bounded reason required");
        try{Long.parseLong(expectedEngineRevision);if(expectedRequestRevision!=null)Long.parseLong(expectedRequestRevision);}
        catch(NumberFormatException overflow){throw new IllegalArgumentException("Cancellation revision exceeds native BIGINT range",overflow);}
    }
}
