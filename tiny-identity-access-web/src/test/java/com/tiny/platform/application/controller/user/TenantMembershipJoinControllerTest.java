package com.tiny.platform.application.controller.user;

import com.tiny.platform.infrastructure.auth.user.pbac.JdbcTenantMembershipOperations;
import com.tiny.platform.infrastructure.auth.user.pbac.JdbcTenantMembershipQueries;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class TenantMembershipJoinControllerTest {
    private final JdbcTenantMembershipOperations operations = mock(JdbcTenantMembershipOperations.class);
    private final JdbcTenantMembershipQueries queries = mock(JdbcTenantMembershipQueries.class);
    private final org.springframework.test.web.servlet.MockMvc mvc = MockMvcBuilders.standaloneSetup(
            new TenantMembershipController(operations, queries)).build();

    @Test
    void reportsAnOutOfBoundsMembershipPageAsBadRequest() throws Exception {
        when(queries.list(0, 200)).thenThrow(JdbcTenantMembershipQueries.InvalidPage.class);
        mvc.perform(get("/sys/tenant-memberships").param("size", "200"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("invalid_membership_page"));
    }

    @Test
    void createsMembershipForExactIdentityAndReturnsRevision() throws Exception {
        when(operations.join(42)).thenReturn(new JdbcTenantMembershipOperations.View("84", "42", "3", "ACTIVE", "1"));
        mvc.perform(post("/sys/tenant-memberships/join").contentType("application/json").content("{\"userId\":\"42\"}"))
                .andExpect(status().isCreated())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.membershipId").value("84"))
                .andExpect(jsonPath("$.revision").value("1"));
        verify(operations).join(42);
    }

    @Test
    void rejectsClientSelectedTenantAndInvalidUserIdentifiers() throws Exception {
        for (String body : List.of("{}", "{\"userId\":42}", "{\"userId\":\"042\"}",
                "{\"userId\":\"9223372036854775808\"}", "{\"userId\":\"42\",\"tenantId\":\"3\"}",
                "{\"userId\":\"42\",\"roleId\":\"5\"}")) {
            mvc.perform(post("/sys/tenant-memberships/join").contentType("application/json").content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("invalid_membership_join"));
        }
        verifyNoInteractions(operations);
    }
}
