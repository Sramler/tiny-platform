package com.tiny.platform.numbering.client;

import com.tiny.platform.numbering.api.NumberingFacade;
import com.tiny.platform.numbering.grpc.v1.NumberingServiceGrpc;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.context.annotation.Bean;
import org.springframework.grpc.client.ImportGrpcClients;
import org.springframework.grpc.client.GlobalClientInterceptor;
import org.springframework.grpc.client.interceptor.security.BearerTokenAuthenticationInterceptor;
import org.springframework.grpc.client.interceptor.security.TokenSupplier;

@AutoConfiguration
@ImportGrpcClients(
        target = "tiny-numbering",
        types = NumberingServiceGrpc.NumberingServiceBlockingStub.class)
public class NumberingGrpcClientAutoConfiguration {

    /**
     * Uses Spring gRPC's standard bearer-token interceptor. Applications may provide
     * a request-token relay supplier or Spring's ClientCredentialsTokenSupplier.
     * Keeping token acquisition outside this module avoids storing credentials in the
     * numbering client while still making every generated stub authenticated.
     */
    @Bean
    @GlobalClientInterceptor
    @ConditionalOnBean(TokenSupplier.class)
    @ConditionalOnMissingBean(BearerTokenAuthenticationInterceptor.class)
    BearerTokenAuthenticationInterceptor numberingBearerTokenInterceptor(
            TokenSupplier tokenSupplier) {
        return new BearerTokenAuthenticationInterceptor(tokenSupplier);
    }

    @Bean
    @ConditionalOnMissingBean(NumberingFacade.class)
    NumberingFacade grpcNumberingFacade(
            NumberingServiceGrpc.NumberingServiceBlockingStub stub) {
        return new GrpcNumberingFacade(stub);
    }
}
