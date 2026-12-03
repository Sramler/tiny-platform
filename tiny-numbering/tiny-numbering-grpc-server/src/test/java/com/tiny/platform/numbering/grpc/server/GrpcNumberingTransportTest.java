package com.tiny.platform.numbering.grpc.server;

import com.tiny.platform.numbering.api.*;
import com.tiny.platform.numbering.grpc.v1.*;
import io.grpc.*;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import io.grpc.stub.MetadataUtils;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Real TCP protocol/bean boundary proof; issuer/source/PDP verification belongs to native port integration tests. */
class GrpcNumberingTransportTest {
    private static final Metadata.Key<String> CALLER=Metadata.Key.of("test-caller",Metadata.ASCII_STRING_MARSHALLER);
    private Server server;private ManagedChannel channel;
    private AuthorizedNumberingFacade numbers;
    private AuthorizedNumberingBusinessFlowFacade flows;
    @BeforeEach void start()throws Exception{
        numbers=mock(AuthorizedNumberingFacade.class);flows=mock(AuthorizedNumberingBusinessFlowFacade.class);
        var service=new GrpcNumberingService(numbers,flows,mock(AuthorizedRegulatoryNumberingFacade.class));
        ServerInterceptor testAuthentication=new ServerInterceptor(){
            @Override public <ReqT,RespT> ServerCall.Listener<ReqT> interceptCall(ServerCall<ReqT,RespT> call,Metadata headers,ServerCallHandler<ReqT,RespT> next){
                var listener=next.startCall(call,headers);
                return new ForwardingServerCallListener.SimpleForwardingServerCallListener<>(listener){
                    @Override public void onHalfClose(){
                        var previous=SecurityContextHolder.getContext();
                        try{var current=SecurityContextHolder.createEmptyContext();
                            if("legacy-authority-caller".equals(headers.get(CALLER)))current.setAuthentication(UsernamePasswordAuthenticationToken.authenticated("test-user",null,List.of(new SimpleGrantedAuthority("numbering:flow:read"))));
                            SecurityContextHolder.setContext(current);super.onHalfClose();
                        }finally{SecurityContextHolder.setContext(previous);}
                    }
                };
            }
        };
        server=NettyServerBuilder.forPort(0).addService(ServerInterceptors.intercept(service,testAuthentication)).build().start();
        channel=ManagedChannelBuilder.forAddress("127.0.0.1",server.getPort()).usePlaintext().build();
    }
    @AfterEach void stop()throws Exception{
        if(channel!=null)channel.shutdownNow().awaitTermination(5,TimeUnit.SECONDS);
        if(server!=null)server.shutdownNow().awaitTermination(5,TimeUnit.SECONDS);
        SecurityContextHolder.clearContext();
    }
    @Test void unauthenticatedCallNeverReachesTheAuthorizedDomainPort(){
        var stub=NumberingServiceGrpc.newBlockingStub(channel).withDeadlineAfter(5,TimeUnit.SECONDS);
        assertThatThrownBy(()->stub.generateAndBind(GenerateAndBindRequest.getDefaultInstance())).isInstanceOfSatisfying(StatusRuntimeException.class,error->assertThat(error.getStatus().getCode()).isEqualTo(Status.Code.UNAUTHENTICATED));
        verifyNoInteractions(numbers,flows);
    }
    @Test void coarseAuthorityCannotOverrideTheNativePortDenialOrLeakIdentityToNextCall(){
        when(flows.externalNumbers("invoice","42")).thenThrow(new AccessDeniedException("private current policy detail"));
        var headers=new Metadata();headers.put(CALLER,"legacy-authority-caller");
        var stub=NumberingServiceGrpc.newBlockingStub(channel).withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers)).withDeadlineAfter(5,TimeUnit.SECONDS);
        var request=AggregateReferenceRequest.newBuilder().setAggregateType("invoice").setAggregateId("42").build();
        assertThatThrownBy(()->stub.listExternalNumbers(request)).isInstanceOfSatisfying(StatusRuntimeException.class,error->{assertThat(error.getStatus().getCode()).isEqualTo(Status.Code.PERMISSION_DENIED);assertThat(error.getMessage()).doesNotContain("private current policy detail");});
        verify(flows).externalNumbers("invoice","42");
        assertThatThrownBy(()->NumberingServiceGrpc.newBlockingStub(channel).withDeadlineAfter(5,TimeUnit.SECONDS).listExternalNumbers(request))
            .isInstanceOfSatisfying(StatusRuntimeException.class,error->assertThat(error.getStatus().getCode()).isEqualTo(Status.Code.UNAUTHENTICATED));
        verifyNoMoreInteractions(flows);
    }
}
