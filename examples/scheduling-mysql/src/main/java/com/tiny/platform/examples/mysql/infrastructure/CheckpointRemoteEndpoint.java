package com.tiny.platform.examples.mysql.infrastructure;

import com.google.protobuf.StringValue;
import com.sun.net.httpserver.HttpServer;
import com.tiny.platform.infrastructure.scheduling.executor.transport.*;
import com.tiny.platform.infrastructure.scheduling.service.*;
import io.grpc.*;
import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import io.grpc.stub.MetadataUtils;
import io.grpc.stub.ServerCalls;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.*;
import tools.jackson.databind.ObjectMapper;

/**
 * 本机真实 HTTP/gRPC 检查点执行端：使用调度模块标准信封，不另造业务传输协议。
 * 仅监听回环地址并校验独立服务凭证，PLATFORM 白名单；不开放任意 SQL、URL 或脚本。
 * 当前仅支持 SYNC，不把本机服务当作跨机部署、异步回调或进程恢复验收。
 */
public final class CheckpointRemoteEndpoint implements AutoCloseable {
    private static final Metadata.Key<String> AUTH=Metadata.Key.of("authorization",Metadata.ASCII_STRING_MARSHALLER);
    private final ObjectMapper json=new ObjectMapper();
    private final CheckpointBeanHandler business;
    private final String credential;
    // 同步业务最多占用两个请求线程，控制通道保留处理余量，拒绝时不自动重试业务。
    private final Semaphore executions=new Semaphore(2);
    private final ThreadPoolExecutor requests=new ThreadPoolExecutor(6,6,0,TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(16),new ThreadPoolExecutor.AbortPolicy());
    private final HttpServer http;
    private final Server grpc;
    private final ManagedChannel channel;
    private final HttpJobExchange httpExchange;
    private final GrpcJobExchange grpcExchange;

    public CheckpointRemoteEndpoint(CheckpointExportStore store,long delayMillis,String credential) throws Exception {
        if(credential==null || credential.length()<32)throw new IllegalArgumentException("必须配置独立强服务凭证");
        this.credential="Bearer "+credential;
        business=new CheckpointBeanHandler(store,delayMillis);
        http=HttpServer.create(new InetSocketAddress("127.0.0.1",0),16);
        http.setExecutor(requests);
        http.createContext("/checkpoint",exchange->{
            try(exchange){
                int status=200;byte[] response=new byte[0];
                try{
                    authenticate(exchange.getRequestHeaders().getFirst("Authorization"));
                    if(!"POST".equals(exchange.getRequestMethod()) || !"/checkpoint".equals(exchange.getRequestURI().toString()))
                        throw new IllegalArgumentException("不支持的操作路径");
                    byte[] body=exchange.getRequestBody().readNBytes(16385);
                    if(body.length>16384)throw new IllegalArgumentException("请求过大");
                    response=json.writeValueAsBytes(dispatch(body));
                }catch(SecurityException denied){status=403;}
                catch(IllegalArgumentException invalid){status=400;}
                catch(Exception uncertain){status=503;}
                exchange.getResponseHeaders().set("Content-Type","application/json");
                exchange.sendResponseHeaders(status,response.length);
                exchange.getResponseBody().write(response);
            }
        });
        grpc=NettyServerBuilder.forAddress(new InetSocketAddress("127.0.0.1",0)).executor(requests)
                .maxInboundMessageSize(16384).intercept(new ServerInterceptor(){
                    public <Q,S> ServerCall.Listener<Q> interceptCall(ServerCall<Q,S> call,Metadata headers,ServerCallHandler<Q,S> next){
                        try{authenticate(headers.get(AUTH));return next.startCall(call,headers);}
                        catch(SecurityException denied){call.close(Status.UNAUTHENTICATED,new Metadata());return new ServerCall.Listener<>(){};}
                    }
                }).addService(ServerServiceDefinition.builder("tiny.scheduling.v1.Job")
                    .addMethod(GrpcJobExchange.METHOD,ServerCalls.asyncUnaryCall((request,observer)->{
                        try{
                            observer.onNext(StringValue.of(json.writeValueAsString(dispatch(request.getValue().getBytes(StandardCharsets.UTF_8)))));
                            observer.onCompleted();
                        }catch(SecurityException denied){observer.onError(Status.PERMISSION_DENIED.asRuntimeException());}
                        catch(IllegalArgumentException invalid){observer.onError(Status.INVALID_ARGUMENT.asRuntimeException());}
                        catch(Exception uncertain){observer.onError(Status.UNAVAILABLE.asRuntimeException());}
                    })).build()).build().start();
        http.start();
        channel=NettyChannelBuilder.forAddress("127.0.0.1",grpc.getPort()).usePlaintext().build();
        var headers=new Metadata();headers.put(AUTH,this.credential);
        grpcExchange=new GrpcJobExchange(ClientInterceptors.intercept(channel,MetadataUtils.newAttachHeadersInterceptor(headers)),Duration.ofSeconds(90));
        httpExchange=new HttpJobExchange(URI.create("http://127.0.0.1:"+http.getAddress().getPort()+"/checkpoint"),
                Duration.ofSeconds(90),()->Map.of("Authorization",this.credential),true);
    }

    private void authenticate(String supplied){
        if(supplied==null || !MessageDigest.isEqual(credential.getBytes(StandardCharsets.UTF_8),supplied.getBytes(StandardCharsets.UTF_8)))
            throw new SecurityException("服务认证失败");
    }
    private Object dispatch(byte[] bytes) throws Exception {
        var node=json.readTree(bytes);
        if(node.has("operation")){
            var request=json.treeToValue(node,JobControlExchange.Request.class);
            return switch(request.operation()){
                case "pause" -> business.requestPause(request.command());
                case "observeControl" -> business.observeControl(request.command());
                case "resume" -> bounded(()->business.resume(request.command(),invocation(request.resume()),request.checkpoint()));
                default -> throw new IllegalArgumentException("未声明终止能力");
            };
        }
        var request=json.treeToValue(node,RemoteJobHandler.Request.class);
        if(request.tenantId()!=null)throw new SecurityException("仅允许 PLATFORM 示例");
        return switch(request.action()){
            case "submit" -> bounded(()->{
                try{return business.submit(invocation(request),request.parameters());}
                catch(JobPausedException paused){return new JobHandler.Observation(JobHandler.Phase.PAUSED,
                        "checkpoint_"+request.instanceId()+"_"+request.attempt(),null,null);}
            });
            case "query" -> business.query(request.instanceId(),request.attempt(),request.tenantId(),request.remoteId());
            default -> throw new IllegalArgumentException("不支持的业务操作");
        };
    }
    private JobHandler.Invocation invocation(RemoteJobHandler.Request request){
        if(request.tenantId()!=null || request.callbackToken()!=null)throw new SecurityException("不支持的运行域或回调模式");
        Object epoch=request.context().get("executionEpoch"),digest=request.context().get("inputDigest");
        if(!(epoch instanceof Number number) || !(digest instanceof String text) || !text.matches("[0-9a-f]{64}"))
            throw new IllegalArgumentException("缺少执行代次或输入摘要");
        return new JobHandler.Invocation(request.instanceId(),request.attempt(),SchedulingExecutionContext.builder().build(),null,number.longValue(),text);
    }
    private <T> T bounded(Callable<T> operation) throws Exception {
        if(!executions.tryAcquire())throw new RejectedExecutionException("同步业务执行槽已满");
        try{return operation.call();}finally{executions.release();}
    }
    public JobControlHandler handler(JobHandler.Mode mode){
        RemoteJobHandler.Exchange execution;
        JobControlExchange controls;
        if(mode==JobHandler.Mode.HTTP){execution=httpExchange;controls=httpExchange;}
        else if(mode==JobHandler.Mode.GRPC){execution=grpcExchange;controls=grpcExchange;}
        else throw new IllegalArgumentException("仅支持 HTTP/gRPC");
        var remote=new RemoteJobHandler(new JobHandler.Capabilities(mode,JobHandler.ResultMode.SYNC,true,false),
                Set.of("PLATFORM"),execution,parameters->ExampleParameters.require(parameters,Set.of("datasetKey")));
        return new RemoteControlJobHandler(remote,controls,business.controlCapabilities(),Map::of);
    }
    public void close() throws Exception {
        http.stop(0);grpc.shutdown();requests.shutdown();
        if(!requests.awaitTermination(95,TimeUnit.SECONDS))throw new IllegalStateException("仍有未退出的示例请求");
        grpc.awaitTermination(5,TimeUnit.SECONDS);channel.shutdownNow();channel.awaitTermination(5,TimeUnit.SECONDS);httpExchange.close();
    }
}
