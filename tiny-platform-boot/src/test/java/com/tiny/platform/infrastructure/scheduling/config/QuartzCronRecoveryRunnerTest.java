package com.tiny.platform.infrastructure.scheduling.config;

import com.tiny.platform.infrastructure.scheduling.model.SchedulingChain;
import com.tiny.platform.infrastructure.scheduling.repository.SchedulingChainRepository;
import com.tiny.platform.infrastructure.scheduling.service.QuartzSchedulerService;
import com.tiny.platform.infrastructure.scheduling.service.ScheduleRecoveryAuthority;
import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;
import java.util.List;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class QuartzCronRecoveryRunnerTest {
    @Test void shouldSkipWhenNoCronChainNeedsRecovery() throws Exception {
        var repository=mock(SchedulingChainRepository.class);var authority=mock(ScheduleRecoveryAuthority.class);var quartz=mock(QuartzSchedulerService.class);
        when(repository.findAllEnabledWithCron()).thenReturn(List.of());
        new QuartzCronRecoveryRunner(repository,authority,quartz).run(new DefaultApplicationArguments());
        verifyNoInteractions(authority,quartz);
    }
    @Test void shouldRejectMissingOriginalConsentAndContinueWithCurrentConsent() throws Exception {
        var repository=mock(SchedulingChainRepository.class);var authority=mock(ScheduleRecoveryAuthority.class);var quartz=mock(QuartzSchedulerService.class);
        var legacy=chain(1);var valid=chain(2);var failed=chain(3);var malformed=chain(4);
        when(repository.findAllEnabledWithCron()).thenReturn(List.of(legacy,malformed,valid,failed));
        doAnswer(call->{ScheduleRecoveryAuthority.Definition definition=call.getArgument(0);if(definition.chainId()==1 || definition.chainId()==4)throw new SecurityException("No original automatic consent");((Runnable)call.getArgument(1)).run();return null;}).when(authority).recover(any(),any());
        doThrow(new org.quartz.SchedulerException("failed")).when(quartz).recoverMissingChainJob(failed);
        new QuartzCronRecoveryRunner(repository,authority,quartz).run(new DefaultApplicationArguments());
        verify(quartz,never()).recoverMissingChainJob(legacy);verify(quartz,never()).recoverMissingChainJob(malformed);verify(quartz).recoverMissingChainJob(valid);verify(quartz).recoverMissingChainJob(failed);
    }
    private static SchedulingChain chain(long id){var chain=new SchedulingChain();chain.setId(id);chain.setCronExpression("0 0 * * * ?");chain.setCronTimezone("UTC");return chain;}
}
