package com.tiny.platform.accesscontrol.adapter.web.pbac;

import com.tiny.platform.application.controller.role.RoleNavigationGrantController;
import com.tiny.platform.accesscontrol.adapter.web.api.RoleNavigationGrantUseCase;
import java.util.ConcurrentModificationException;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class RoleNavigationGrantErrorsTest {
    private static final String COMMAND="""
        {"commandId":"01a00000-0000-4000-8000-000000000001","expectedRevision":"2",
         "catalogRevision":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
         "addKeys":[],"removeKeys":["MENU:312"]}
        """;
    @Test void missingParentReturnsBadRequest() throws Exception {
        var grants=mock(RoleNavigationGrantUseCase.class);
        when(grants.change(eq(4093L),any())).thenThrow(new IllegalArgumentException("Missing selected parent: MENU:312"));
        MockMvcBuilders.standaloneSetup(new RoleNavigationGrantController(grants)).build()
            .perform(put("/sys/roles/4093/navigation-grants").contentType(MediaType.APPLICATION_JSON).content(COMMAND))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.detail").value("Missing selected parent: MENU:312"));
    }
    @Test void staleRevisionReturnsConflict() throws Exception {
        var grants=mock(RoleNavigationGrantUseCase.class);
        when(grants.change(eq(4093L),any())).thenThrow(new ConcurrentModificationException("Navigation authorization changed; reload before saving"));
        MockMvcBuilders.standaloneSetup(new RoleNavigationGrantController(grants)).build()
            .perform(put("/sys/roles/4093/navigation-grants").contentType(MediaType.APPLICATION_JSON).content(COMMAND))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.detail").value("Navigation authorization changed; reload before saving"));
    }
    @Test void commandContractKeepsExplicitDeltaAndImmutableSnapshot() {
        var selected = new java.util.HashSet<String>(); selected.add("MENU:312");
        var command = new RoleNavigationGrantUseCase.Command(java.util.UUID.randomUUID(), "2", "a".repeat(64), selected, java.util.Set.of());
        selected.clear();
        org.assertj.core.api.Assertions.assertThat(command.addKeys()).containsExactly("MENU:312");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new RoleNavigationGrantUseCase.Command(
            java.util.UUID.randomUUID(), "2", "a".repeat(64), java.util.Set.of("MENU:312"), java.util.Set.of("MENU:312")))
            .isInstanceOf(IllegalArgumentException.class);
        var snapshot = new RoleNavigationGrantUseCase.Snapshot("9007199254740993", "a".repeat(64), java.util.List.of(), command.addKeys());
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> snapshot.selectedKeys().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test void unifiedBusinessChangeDeserializesExplicitIntentAndReturnsOneSnapshot() throws Exception {
        var grants=mock(RoleNavigationGrantUseCase.class);
        when(grants.change(eq(4093L),any())).thenAnswer(invocation->{
            var command=invocation.getArgument(1,RoleNavigationGrantUseCase.Command.class);
            org.assertj.core.api.Assertions.assertThat(command.explicitBusinessPermissionIds()).containsExactly(77L);
            org.assertj.core.api.Assertions.assertThat(command.businessConditions().getFirst().permissionId()).isEqualTo(77L);
            org.assertj.core.api.Assertions.assertThat(command.expectedBusinessRevision()).isEqualTo("b".repeat(64));
            return new RoleNavigationGrantUseCase.Snapshot("3","a".repeat(64),java.util.List.of(),java.util.Set.of(),java.util.List.of("77"),"c".repeat(64));
        });
        String request="""
            {"commandId":"01a00000-0000-4000-8000-000000000002","expectedRevision":"2",
             "catalogRevision":"%s","addKeys":[],"removeKeys":[],
             "businessConditions":[{"permissionId":"77","expectedRevision":"ABSENT","conditionDocument":"{\\\"kind\\\":\\\"constant\\\",\\\"value\\\":false}"}],
             "removeBusinessPermissionIds":[],"explicitBusinessPermissionIds":["77"],"expectedBusinessRevision":"%s"}
            """.formatted("a".repeat(64),"b".repeat(64));
        MockMvcBuilders.standaloneSetup(new RoleNavigationGrantController(grants)).build()
            .perform(put("/sys/roles/4093/navigation-grants").contentType(MediaType.APPLICATION_JSON).content(request))
            .andExpect(status().isOk()).andExpect(jsonPath("$.businessPermissionIds[0]").value("77"))
            .andExpect(jsonPath("$.businessRevision").value("c".repeat(64)));
    }
    @Test void businessRevocationWithoutCurrentSnapshotNeverReachesMutation() throws Exception {
        var grants=mock(RoleNavigationGrantUseCase.class);
        var mvc=MockMvcBuilders.standaloneSetup(new RoleNavigationGrantController(grants)).build();
        for(String revision:java.util.List.of("",",\"expectedBusinessRevision\":null",",\"expectedBusinessRevision\":\"\"")){
            String request="{\"commandId\":\"01a00000-0000-4000-8000-000000000003\",\"expectedRevision\":\"2\",\"catalogRevision\":\""+"a".repeat(64)+"\",\"addKeys\":[],\"removeKeys\":[],\"removeBusinessPermissionIds\":[77]"+revision+"}";
            mvc.perform(put("/sys/roles/4093/navigation-grants").contentType(MediaType.APPLICATION_JSON).content(request)).andExpect(status().isBadRequest());
        }
        verifyNoInteractions(grants);
    }
    @Test void legacyBusinessConstructorsCannotBypassSnapshotRevision(){
        var addition=new com.tiny.platform.identityaccess.application.dto.role.GrantConditionBatchCommand.Addition(77,"ABSENT","{\"kind\":\"constant\",\"value\":false}");
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,()->new RoleNavigationGrantUseCase.Command(java.util.UUID.randomUUID(),"2","a".repeat(64),java.util.Set.of(),java.util.Set.of(),java.util.List.of(addition)));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,()->new RoleNavigationGrantUseCase.Command(java.util.UUID.randomUUID(),"2","a".repeat(64),java.util.Set.of(),java.util.Set.of(),java.util.List.of(),java.util.List.of(77L)));
    }

}
