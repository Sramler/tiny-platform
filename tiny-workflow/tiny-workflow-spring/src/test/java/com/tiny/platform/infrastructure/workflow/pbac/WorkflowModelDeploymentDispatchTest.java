package com.tiny.platform.infrastructure.workflow.pbac;

import com.tiny.platform.infrastructure.workflow.model.*;
import com.tiny.platform.infrastructure.workflow.repository.ProcessModelRepository;
import com.tiny.platform.infrastructure.workflow.service.*;
import com.tiny.platform.application.oauth.workflow.model.ProcessModelQueries;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.workflow.api.*;
import com.tiny.platform.workflow.core.BpmnValidationHelper;
import java.util.*;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class WorkflowModelDeploymentDispatchTest {
    @Test void modelDeployApprovalDoesNotReplaceTheIndependentDeploymentExecution() {
        var repository=mock(ProcessModelRepository.class);var helper=mock(BpmnValidationHelper.class);var validation=mock(ProcessModelBusinessValidationService.class);
        var engine=mock(ProcessEngineService.class);var mutations=mock(WorkflowModelMutations.class);
        var service=new ProcessModelService(repository,helper,validation,engine,mutations,mock(ProcessModelQueries.class));
        var model=new ProcessModelEntity();model.setId(7L);model.setScopeType(ProcessModelScopeType.PLATFORM);model.setModelKey("fixture");model.setName("Fixture");model.setBpmnXml("<definitions/>");model.setStatus(ProcessModelStatus.DRAFT);
        when(repository.findByIdInScope(7L,ProcessModelScopeType.PLATFORM,null)).thenReturn(Optional.of(model));
        var parsed=new BpmnValidationHelper.BpmnValidationResult();parsed.setValid(true);
        when(helper.validateBpmnXml(anyString())).thenReturn(parsed);when(validation.validate(anyString(),eq(ProcessModelScopeType.PLATFORM),isNull())).thenReturn(new ProcessModelBusinessValidationService.BusinessValidationResult(List.of(),List.of()));
        when(mutations.execute(eq("workflow-model.deploy"),eq(7L),any())).thenAnswer(i->i.<Supplier<Object>>getArgument(2).get());
        var denial=new AccessDeniedException("Independent deployment source absent");when(engine.deployProcess(any())).thenThrow(denial);
        try(var scope=mockStatic(TenantContext.class)){
            scope.when(TenantContext::isPlatformScope).thenReturn(true);SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("fixture","unused",List.of()));
            assertSame(denial,assertThrows(AccessDeniedException.class,()->service.deploy(7L)));
            verify(engine).deployProcess(argThat(command->command.source()==WorkflowDeploymentCommand.Source.SAVED_MODEL));verify(repository,never()).saveAndFlush(any());assertNull(model.getDeploymentId());
        }finally{SecurityContextHolder.clearContext();}
    }
}
