package com.tiny.platform.numbering.grpc.server;

import com.tiny.platform.numbering.api.*;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.grpc.server.autoconfigure.GrpcServerFactoryCustomizer;
import org.springframework.grpc.server.DefaultGrpcServerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.grpc.server.service.GrpcService;
import org.springframework.grpc.server.security.AuthenticationProcessInterceptor;
import org.springframework.grpc.server.service.ServerInterceptorFilter;
import com.tiny.platform.numbering.grpc.v1.NumberingServiceGrpc;

/** The composition root must supply all three final PBAC ports before exposing the protocol. */
@AutoConfiguration(afterName="com.tiny.platform.application.config.NumberingRulePbacConfiguration")
@ConditionalOnProperty(prefix="tiny.numbering.grpc",name="enabled",havingValue="true")
public class NumberingGrpcEndpointConfiguration {
    @Bean
    ServerInterceptorFilter numberingGrpcAuthenticationFilter() {
        // Numbering verifies its resource credential in its mandatory service interceptor.
        return (interceptor, service) -> !(interceptor instanceof AuthenticationProcessInterceptor
                && NumberingServiceGrpc.SERVICE_NAME.equals(service.getServiceDescriptor().getName()));
    }

    @Bean
    GrpcServerFactoryCustomizer numberingGrpcFactoryCustomizer(ServerInterceptorFilter numberingGrpcAuthenticationFilter) {
        return factory -> {
            if (factory instanceof DefaultGrpcServerFactory<?> nativeFactory) {
                nativeFactory.setInterceptorFilter(numberingGrpcAuthenticationFilter);
            }
        };
    }

    @Bean public NumberingGrpcAuthenticationInterceptor numberingGrpcAuthenticationInterceptor(org.springframework.security.oauth2.jwt.JwtDecoder decoder,NumberingGrpcCredentialAdmission admission){return new NumberingGrpcAuthenticationInterceptor(decoder,admission);}
    @Bean
    @GrpcService(interceptors=NumberingGrpcAuthenticationInterceptor.class)
    public GrpcNumberingService grpcNumberingService(AuthorizedNumberingFacade numbers,
            AuthorizedNumberingBusinessFlowFacade flows,AuthorizedRegulatoryNumberingFacade regulatory){
        return new GrpcNumberingService(numbers,flows,regulatory);
    }
}
