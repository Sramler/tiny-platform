package com.tiny.platform.accesscontrol.adapter.web.pbac;
import com.tiny.platform.accesscontrol.application.pbac.RoleAssignmentEffects;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.util.List;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.junit.jupiter.api.Assertions.*;
class RoleAssignmentEffectsExceptionHandlerTest {
    @RestController static class Probe {
        @PostMapping("/probe") void submit(){throw new RoleAssignmentEffects.ReviewRequired(new RoleAssignmentEffects.Report("a".repeat(64),7,new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),List.of(2L),13,List.of(new RoleAssignmentEffects.Entry(7,2,3,"access:role:read","role",RoleAssignmentEffects.Status.UNACTIVATED)),false));}
    }
    @Test void returnsLocalConflictWithUnavailableSources()throws Exception {
        MockMvcBuilders.standaloneSetup(new Probe()).setControllerAdvice(new RoleAssignmentEffectsExceptionHandler()).build().perform(post("/probe"))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.roleAssignmentReview.canConfirm").value(false))
            .andExpect(jsonPath("$.roleAssignmentReview.entries[0].status").value("UNACTIVATED"));
    }
    @Test void transportPreservesExplicitReviewWithoutWeakeningIdValidation() {
        String digest="a".repeat(64)+","+"b".repeat(64);
        var request=new com.tiny.platform.application.controller.role.UserRoleChangeRequest(List.of(2),List.of(),digest);
        assertEquals(digest,request.toDelta().activationReviewDigest());
        assertThrows(IllegalArgumentException.class,()->new com.tiny.platform.application.controller.role.UserRoleChangeRequest(List.of(2.5),List.of(),digest));
        assertThrows(IllegalArgumentException.class,()->new com.tiny.platform.application.controller.role.RoleMemberChangeRequest(List.of(7),List.of(),"invalid"));
    }
}
