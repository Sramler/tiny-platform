package com.tiny.platform.tenantmanagement.adapter.web;
import com.tiny.platform.tenantmanagement.application.*;
import com.tiny.platform.tenantmanagement.application.dto.*;
import com.tiny.platform.tenantmanagement.application.model.PlatformTemplateDiffResult;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
class TenantControllerTest {
    TenantQueryUseCase queries;TenantProvisionSubmission submission;TenantBaselineDiff baseline;TenantController controller;
    @BeforeEach void setup(){queries=mock(TenantQueryUseCase.class);submission=mock(TenantProvisionSubmission.class);baseline=mock(TenantBaselineDiff.class);ObjectProvider<TenantProvisionSubmission> provider=mock(ObjectProvider.class);when(provider.getObject()).thenReturn(submission);controller=new TenantController(queries,provider,baseline);}
    @Test void directoryIsPagedAndDoesNotSubmit(){when(queries.query(any(),any())).thenReturn(new TenantQueryUseCase.TenantPage(List.of(),0,0,0,10));assertThat(controller.list(new TenantRequestDto(),org.springframework.data.domain.PageRequest.of(0,10)).getHeaders().getCacheControl()).isEqualTo("no-store");verifyNoInteractions(submission,baseline);}
    @Test void precheckReturnsOriginalServerReceipt(){var command=new TenantProvisionSubmission.Prepare("def-1",Map.of("tenantCode","native"));var receipt=new TenantProvisionSubmission.Prepared("nonce","def-1","hash","PLATFORM",null,Map.of("tenantCode","native"));when(submission.prepare(command)).thenReturn(receipt);assertThat(controller.precheck(new TenantController.PrepareRequest(command.expectedDefinitionId(),command.input())).getBody()).isEqualTo(receipt);verifyNoInteractions(queries,baseline);}
    @Test void commitOnlySubmitsOpaqueReceiptAndReturnsPendingApproval(){var command=new TenantProvisionSubmission.Commit("def-1","nonce");var result=new TenantProvisionSubmission.Submitted("PENDING_APPROVAL","42","instance-1");when(submission.submit(command)).thenReturn(result);var response=controller.create(new TenantController.CommitRequest(command.expectedDefinitionId(),command.confirmationId()));assertThat(response.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);assertThat(response.getBody()).isEqualTo(result);assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");verifyNoInteractions(queries,baseline);}
    @Test void diffHasIndependentFinalPort(){var result=new PlatformTemplateDiffResult(9L,new PlatformTemplateDiffResult.Summary(0,0,0,0,0),List.of());when(baseline.diff(9)).thenReturn(result);assertThat(controller.diffPlatformTemplate(9L).getBody()).isEqualTo(result);verifyNoInteractions(submission,queries);}
}
