package com.tiny.platform.numbering.grpc.server;

import io.grpc.*;
import java.util.Objects;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;

/** Each callback verifies native current state and owns its thread-local credential boundary. */
public final class NumberingGrpcAuthenticationInterceptor implements ServerInterceptor {
    private static final Metadata.Key<String> AUTHORIZATION=Metadata.Key.of("authorization",Metadata.ASCII_STRING_MARSHALLER);
    private final JwtDecoder decoder; private final NumberingGrpcCredentialAdmission admission;
    public NumberingGrpcAuthenticationInterceptor(JwtDecoder decoder,NumberingGrpcCredentialAdmission admission){this.decoder=Objects.requireNonNull(decoder);this.admission=Objects.requireNonNull(admission);}
    @Override public <ReqT,RespT> ServerCall.Listener<ReqT> interceptCall(ServerCall<ReqT,RespT> call,Metadata headers,ServerCallHandler<ReqT,RespT> next){
        admission.clear();
        Jwt jwt;ServerCall.Listener<ReqT> listener;
        try{
            var values=headers.getAll(AUTHORIZATION);if(values==null)throw new IllegalArgumentException("Bearer required");
            var iterator=values.iterator();String header=iterator.next();if(iterator.hasNext()||!header.startsWith("Bearer ")||header.length()>32768||header.substring(7).isBlank()||header.substring(7).contains(" "))throw new IllegalArgumentException("Single bearer required");
            jwt=decoder.decode(header.substring(7));
            try(var boundary=admission.bind(jwt)){listener=next.startCall(call,headers);}
        }catch(RuntimeException rejected){admission.clear();call.close(Status.UNAUTHENTICATED.withDescription("Numbering credential rejected"),new Metadata());return new ServerCall.Listener<>(){};}
        return new ForwardingServerCallListener.SimpleForwardingServerCallListener<>(listener){
            private boolean rejected;
            private void callback(Runnable work){
                admission.clear();if(rejected)return;
                NumberingGrpcCredentialAdmission.Boundary boundary;
                try{boundary=admission.bind(jwt);}catch(RuntimeException failure){rejected=true;admission.clear();call.close(Status.UNAUTHENTICATED.withDescription("Numbering credential rejected"),new Metadata());return;}
                try(boundary){work.run();}catch(RuntimeException failure){rejected=true;call.close(Status.INTERNAL.withDescription("Numbering callback failed"),new Metadata());}finally{admission.clear();}
            }
            @Override public void onMessage(ReqT message){callback(()->super.onMessage(message));}
            @Override public void onHalfClose(){callback(super::onHalfClose);}
            @Override public void onReady(){callback(super::onReady);}
            @Override public void onComplete(){callback(super::onComplete);}
            @Override public void onCancel(){callback(super::onCancel);}
        };
    }
}
