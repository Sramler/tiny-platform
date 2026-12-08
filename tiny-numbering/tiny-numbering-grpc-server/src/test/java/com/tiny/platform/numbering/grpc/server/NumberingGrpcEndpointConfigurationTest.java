package com.tiny.platform.numbering.grpc.server;

import com.tiny.platform.numbering.api.*;
import com.tiny.platform.numbering.grpc.v1.NumberingServiceGrpc;
import io.grpc.ServerInterceptor;
import io.grpc.ServerServiceDefinition;
import org.springframework.grpc.server.security.AuthenticationProcessInterceptor;
import org.springframework.grpc.server.service.ServerInterceptorFilter;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class NumberingGrpcEndpointConfigurationTest {
    private final ApplicationContextRunner context=new ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(NumberingGrpcEndpointConfiguration.class));
    @Test void enabledEndpointRequiresAllThreeAuthorizedPorts(){
        context.withPropertyValues("tiny.numbering.grpc.enabled=true")
            .withBean(NumberingFacade.class,()->mock(NumberingFacade.class))
            .withBean(NumberingBusinessFlowFacade.class,()->mock(NumberingBusinessFlowFacade.class))
            .withBean(RegulatoryNumberingFacade.class,()->mock(RegulatoryNumberingFacade.class))
            .run(application->assertThat(application).hasFailed());
    }
    @Test void authorizedPortsWithoutVerifiedCredentialCompositionFailStartup(){
        context.withPropertyValues("tiny.numbering.grpc.enabled=true")
            .withBean(AuthorizedNumberingFacade.class,()->mock(AuthorizedNumberingFacade.class))
            .withBean(AuthorizedNumberingBusinessFlowFacade.class,()->mock(AuthorizedNumberingBusinessFlowFacade.class))
            .withBean(AuthorizedRegulatoryNumberingFacade.class,()->mock(AuthorizedRegulatoryNumberingFacade.class))
            .run(application->assertThat(application).hasFailed());
    }
    @Test void explicitAuthorizedCompositionPublishesTheGeneratedProtocol(){
        context.withPropertyValues("tiny.numbering.grpc.enabled=true")
            .withBean(org.springframework.security.oauth2.jwt.JwtDecoder.class,()->mock(org.springframework.security.oauth2.jwt.JwtDecoder.class))
            .withBean(NumberingGrpcCredentialAdmission.class,()->mock(NumberingGrpcCredentialAdmission.class))
            .withBean(AuthorizedNumberingFacade.class,()->mock(AuthorizedNumberingFacade.class))
            .withBean(AuthorizedNumberingBusinessFlowFacade.class,()->mock(AuthorizedNumberingBusinessFlowFacade.class))
            .withBean(AuthorizedRegulatoryNumberingFacade.class,()->mock(AuthorizedRegulatoryNumberingFacade.class))
            .run(application->{assertThat(application).hasNotFailed().hasSingleBean(GrpcNumberingService.class);
                var service = application.getBean(GrpcNumberingService.class).bindService();
                assertThat(service.getMethods()).hasSize(16);
                assertThat(service.getServiceDescriptor().getName()).isEqualTo(NumberingServiceGrpc.SERVICE_NAME);
                var filter = application.getBean(ServerInterceptorFilter.class);
                var globalAuthentication = mock(AuthenticationProcessInterceptor.class);
                assertThat(filter.filter(globalAuthentication, service)).isFalse();
                assertThat(filter.filter(globalAuthentication, ServerServiceDefinition.builder("other.Service").build())).isTrue();
                assertThat(filter.filter(mock(ServerInterceptor.class), service)).isTrue();});
    }
    @Test void transportIsOnlyCreatedWhenTheCompositionRootEnablesIt(){
        context.run(application->assertThat(application).hasNotFailed().doesNotHaveBean(GrpcNumberingService.class));
    }
}
