package com.tiny.platform.infrastructure.scheduling.executor.transport;

import com.sun.net.httpserver.HttpServer;
import com.tiny.platform.infrastructure.scheduling.service.*;
import org.junit.jupiter.api.Test;
import java.net.*;
import java.time.Duration;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

/** 隔离本机随机端口协议测试；不依赖业务库、外部服务或平台登录。 */
class HttpJobExchangeTest {
    @Test void realHttpMustTransmitSeparatedInputAndDecodeBusinessResult() throws Exception {
        var body=new AtomicReference<String>();
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/job",exchange->{
            try(exchange) {
                body.set(new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8));
                var result="{\"phase\":\"SUCCESS\",\"remoteId\":\"r-1\",\"result\":{\"rows\":100},\"errorCode\":null}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200,result.length); exchange.getResponseBody().write(result);
            }
        });
        server.start();
        try(var transport=new HttpJobExchange(URI.create("http://127.0.0.1:"+server.getAddress().getPort()+"/job"),Duration.ofSeconds(2),Map::of,true)) {
            var handler=new RemoteJobHandler(new JobHandler.Capabilities(JobHandler.Mode.HTTP,JobHandler.ResultMode.SYNC,false,false),Set.of("PLATFORM"),transport,p->{});
            var result=handler.submit(new JobHandler.Invocation(21L,1,SchedulingExecutionContext.builder().chainRunId(42L).build(),null),Map.of("batchDate","2026-09-21"));
            assertEquals(JobHandler.Phase.SUCCESS,result.phase());
            assertEquals(100,((Map<?,?>)result.result()).get("rows"));
            var json=new tools.jackson.databind.ObjectMapper().readTree(body.get());
            assertEquals(42,json.get("context").get("chainRunId").asInt());
            assertEquals(1,json.get("parameters").size());
            assertEquals("job:21:1",json.get("idempotencyKey").asString());
            assertTrue(json.get("callbackToken").isNull());
        } finally { server.stop(0); }
    }
    @Test void redirectMustNotBeFollowed() throws Exception {
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/job",exchange->{try(exchange){exchange.getResponseHeaders().set("Location","/unexpected");exchange.sendResponseHeaders(302,-1);}});
        server.start();
        try(var transport=new HttpJobExchange(URI.create("http://127.0.0.1:"+server.getAddress().getPort()+"/job"),Duration.ofSeconds(2),Map::of,true)) {
            assertThrows(java.io.IOException.class,()->transport.exchange(new RemoteJobHandler.Request("query",1L,1,null,"job:1:1","r",Map.of(),Map.of(),null,Map.of())));
        } finally { server.stop(0); }
    }
}
