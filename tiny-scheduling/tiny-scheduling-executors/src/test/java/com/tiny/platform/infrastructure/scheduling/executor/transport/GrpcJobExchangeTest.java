package com.tiny.platform.infrastructure.scheduling.executor.transport;

import com.google.protobuf.StringValue;
import com.tiny.platform.infrastructure.scheduling.service.JobHandler;
import io.grpc.ServerServiceDefinition;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder;
import io.grpc.stub.ServerCalls;
import org.junit.jupiter.api.Test;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;

/** 独立本机 gRPC 往返；不使用 examples 的业务协议或数据库。 */
class GrpcJobExchangeTest {
    @Test void queryUsesGenericProtocolAndDecodesTerminalResult() throws Exception {
        var server=NettyServerBuilder.forAddress(new InetSocketAddress("127.0.0.1",0))
                .addService(ServerServiceDefinition.builder("tiny.scheduling.v1.Job")
                        .addMethod(GrpcJobExchange.METHOD,ServerCalls.asyncUnaryCall((request,observer)->{
                            observer.onNext(StringValue.of("{\"phase\":\"SUCCESS\",\"remoteId\":\"r-1\",\"result\":12,\"errorCode\":null}"));
                            observer.onCompleted();
                        })).build()).build().start();
        var channel=NettyChannelBuilder.forAddress("127.0.0.1",server.getPort()).usePlaintext().build();
        try {
            var transport=new GrpcJobExchange(channel,Duration.ofSeconds(3));
            var result=transport.exchange(new RemoteJobHandler.Request("query",1L,1,null,"job:1:1","r-1",Map.of(),Map.of(),null,Map.of()));
            assertEquals(JobHandler.Phase.SUCCESS,result.phase());
            assertEquals("r-1",result.remoteId());
            assertEquals(12,result.result());
        } finally {
            channel.shutdownNow().awaitTermination(5,TimeUnit.SECONDS);
            server.shutdownNow().awaitTermination(5,TimeUnit.SECONDS);
        }
    }
}
