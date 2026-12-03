package com.tiny.platform.numbering.client;

import io.grpc.CallOptions;
import io.grpc.Channel;
import io.grpc.ClientCall;
import io.grpc.ClientInterceptor;
import io.grpc.Metadata;
import io.grpc.MethodDescriptor;
import org.junit.jupiter.api.Test;
import org.springframework.grpc.client.interceptor.security.BearerTokenAuthenticationInterceptor;

import java.io.ByteArrayInputStream;
import java.io.InputStream;

import static org.assertj.core.api.Assertions.assertThat;

class NumberingGrpcClientAutoConfigurationTest {

    @Test
    void interceptorWritesAuthorizationMetadata() {
        CapturingChannel channel = new CapturingChannel();
        ClientInterceptor interceptor = new NumberingGrpcClientAutoConfiguration()
                .numberingBearerTokenInterceptor(() -> "access-token");
        ClientCall<String, String> call = interceptor.interceptCall(method(), CallOptions.DEFAULT, channel);

        call.start(new ClientCall.Listener<>() { }, new Metadata());

        assertThat(channel.authorization).isEqualTo("Bearer access-token");
    }

    private static MethodDescriptor<String, String> method() {
        MethodDescriptor.Marshaller<String> marshaller = new MethodDescriptor.Marshaller<>() {
            @Override public InputStream stream(String value) {
                return new ByteArrayInputStream(value.getBytes());
            }
            @Override public String parse(InputStream stream) { return ""; }
        };
        return MethodDescriptor.<String, String>newBuilder()
                .setType(MethodDescriptor.MethodType.UNARY)
                .setFullMethodName("tiny.numbering.v1.NumberingService/GenerateAndBind")
                .setRequestMarshaller(marshaller).setResponseMarshaller(marshaller).build();
    }

    private static final class CapturingChannel extends Channel {
        private String authorization;

        @Override
        public String authority() { return "test"; }

        @Override
        public <RequestT, ResponseT> ClientCall<RequestT, ResponseT> newCall(
                MethodDescriptor<RequestT, ResponseT> method, CallOptions options) {
            return new ClientCall<>() {
                @Override public void start(Listener<ResponseT> listener, Metadata headers) {
                    authorization = headers.get(Metadata.Key.of(
                            "authorization", Metadata.ASCII_STRING_MARSHALLER));
                }
                @Override public void request(int count) { }
                @Override public void cancel(String message, Throwable cause) { }
                @Override public void halfClose() { }
                @Override public void sendMessage(RequestT message) { }
            };
        }
    }
}
