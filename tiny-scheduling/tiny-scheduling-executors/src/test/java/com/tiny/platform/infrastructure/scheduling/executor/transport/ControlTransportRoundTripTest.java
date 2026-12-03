package com.tiny.platform.infrastructure.scheduling.executor.transport;

import com.google.protobuf.StringValue;
import com.sun.net.httpserver.HttpServer;
import com.tiny.platform.infrastructure.scheduling.service.*;
import io.grpc.ServerServiceDefinition;
import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import io.grpc.stub.ServerCalls;
import org.apache.sshd.common.config.keys.KeyUtils;
import org.apache.sshd.server.SshServer;
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import tools.jackson.databind.ObjectMapper;
import java.io.*;
import java.net.*;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static com.tiny.platform.infrastructure.scheduling.service.JobControlHandler.*;
import static org.junit.jupiter.api.Assertions.*;

/** 真实本机端口的控制协议往返；执行端为协议夹具，不冒充 SSH Pod/MySQL 卸载业务验收。 */
class ControlTransportRoundTripTest {
    @TempDir Path directory;
    private final ObjectMapper json=new ObjectMapper();
    private final ExecutionIdentity identity=new ExecutionIdentity(12L,1,2,null);
    private String response(String input) {
        var request=json.readValue(input,JobControlExchange.Request.class);
        var command=request.command();
        assertEquals(identity,command.execution());
        var phase=switch(request.operation()) {case "pause","observeControl"->ControlPhase.PAUSED;case "resume"->ControlPhase.RESUMED;default->ControlPhase.TERMINATED;};
        if(phase==ControlPhase.RESUMED) {
            assertEquals("job:12:1:epoch:2",request.resume().idempotencyKey());
            assertEquals("digest",request.checkpoint().inputDigest());
        }
        return json.writeValueAsString(new ControlObservation(command.commandId(),identity,phase,
                phase==ControlPhase.PAUSED?new Checkpoint("checkpoint-12","v1","digest"):null,"receipt",
                phase==ControlPhase.RESUMED?JobHandler.Observation.success(Map.of("rows",12)):null));
    }
    private void verify(JobControlExchange transport) throws Exception {
        for(var action:Action.values()) {
            var command=new Command(UUID.randomUUID(),identity,action,0,Instant.parse("2099-01-01T00:00:00Z"),"protocol acceptance");
            var resume=action==Action.RESUME?new RemoteJobHandler.Request("resume",12L,1,null,"job:12:1:epoch:2",null,
                    Map.of("executionEpoch",2),Map.of(),null,Map.of()):null;
            var result=transport.exchangeControl(new JobControlExchange.Request(action.name().toLowerCase(Locale.ROOT),command,resume,
                    action==Action.RESUME?new Checkpoint("checkpoint-12","v1","digest"):null,Map.of()));
            assertEquals(command.commandId(),result.commandId());assertEquals(identity,result.execution());
            if(action==Action.RESUME)assertEquals(12,((Map<?,?>)result.result().result()).get("rows"));
            if(action==Action.PAUSE)assertEquals("digest",result.checkpoint().inputDigest());
            if(action==Action.TERMINATE)assertEquals(ControlPhase.TERMINATED,result.phase());
        }
    }
    @ParameterizedTest @EnumSource(value=JobHandler.Mode.class,names={"HTTP","GRPC","SHELL"})
    void controlAndSynchronousResumeResultSurviveRealTransport(JobHandler.Mode mode) throws Exception {
        if(mode==JobHandler.Mode.HTTP) {
            var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
            server.createContext("/job",exchange->{try(exchange){byte[] bytes=response(new String(exchange.getRequestBody().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8)).getBytes(java.nio.charset.StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200,bytes.length);exchange.getResponseBody().write(bytes);}});server.start();
            try(var transport=new HttpJobExchange(URI.create("http://127.0.0.1:"+server.getAddress().getPort()+"/job"),Duration.ofSeconds(5),Map::of,true)){verify(transport);}
            finally{server.stop(0);}return;
        }
        if(mode==JobHandler.Mode.GRPC) {
            var server=NettyServerBuilder.forAddress(new InetSocketAddress("127.0.0.1",0)).addService(ServerServiceDefinition.builder("tiny.scheduling.v1.Job")
                    .addMethod(GrpcJobExchange.METHOD,ServerCalls.asyncUnaryCall((request,observer)->{try{observer.onNext(StringValue.of(response(request.getValue())));observer.onCompleted();}catch(Throwable failure){observer.onError(failure);}})).build()).build().start();
            var channel=NettyChannelBuilder.forAddress("127.0.0.1",server.getPort()).usePlaintext().build();
            try{verify(new GrpcJobExchange(channel,Duration.ofSeconds(5)));}
            finally{channel.shutdownNow().awaitTermination(5,TimeUnit.SECONDS);server.shutdownNow().awaitTermination(5,TimeUnit.SECONDS);}return;
        }
        var server=SshServer.setUpDefaultServer();var keys=new SimpleGeneratorHostKeyProvider(directory.resolve("host.key"));
        server.setHost("127.0.0.1");server.setPort(0);server.setKeyPairProvider(keys);
        String password=UUID.randomUUID().toString();server.setPasswordAuthenticator((user,value,session)->user.equals("worker")&&password.equals(value));
        server.setCommandFactory((session,name)->new org.apache.sshd.server.command.Command(){
            InputStream in;OutputStream out;org.apache.sshd.server.ExitCallback callback;Thread thread;
            public void setInputStream(InputStream value){in=value;} public void setOutputStream(OutputStream value){out=value;}
            public void setErrorStream(OutputStream value){} public void setExitCallback(org.apache.sshd.server.ExitCallback value){callback=value;}
            public void start(org.apache.sshd.server.channel.ChannelSession channel,org.apache.sshd.server.Environment environment){
                thread=new Thread(()->{try{if(!"job-agent".equals(name))throw new IOException("command denied");
                    out.write(response(new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8)).getBytes(java.nio.charset.StandardCharsets.UTF_8));out.flush();callback.onExit(0);
                }catch(Throwable failure){callback.onExit(1);}},"control-ssh-fixture");thread.setDaemon(true);thread.start();
            }
            public void destroy(org.apache.sshd.server.channel.ChannelSession channel){if(thread!=null)thread.interrupt();}
        });server.start();
        try{verify(new SshJobExchange("127.0.0.1",server.getPort(),"worker",KeyUtils.getFingerPrint(keys.loadKeys(null).iterator().next().getPublic()),
                "job-agent",SshJobExchange.Authentication.PASSWORD,null,()->password));}finally{server.stop(true);}
    }
}
