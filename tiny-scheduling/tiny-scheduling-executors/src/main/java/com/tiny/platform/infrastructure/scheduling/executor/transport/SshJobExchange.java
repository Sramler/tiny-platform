package com.tiny.platform.infrastructure.scheduling.executor.transport;

import com.tiny.platform.infrastructure.scheduling.service.JobHandler;
import java.io.*;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.function.Supplier;
import org.apache.sshd.client.SshClient;
import org.apache.sshd.client.session.ClientSession;
import org.apache.sshd.client.channel.ClientChannelEvent;
import org.apache.sshd.client.auth.pubkey.UserAuthPublicKeyFactory;
import org.apache.sshd.client.auth.password.UserAuthPasswordFactory;
import org.apache.sshd.common.config.keys.KeyUtils;
import org.apache.sshd.common.config.keys.FilePasswordProvider;
import org.apache.sshd.common.keyprovider.FileKeyPairProvider;
import tools.jackson.databind.ObjectMapper;

/**
 * SSH 白名单命令通道：用户名及密码/私钥由用户的受控部署配置选择，禁止认证失败后自动降级。
 * AuthorizedKeysFile 属于服务器的公钥授权配置，不是客户端认证方式。
 * 断开 SSH 只代表连接结束，不能推断远端业务已取消；异步进度由远端任务协议返回。
 */
public final class SshJobExchange implements RemoteJobHandler.Exchange, JobControlExchange {
    public enum Authentication { PASSWORD, PRIVATE_KEY }
    private final String host, username, fingerprint, command;
    private final int port;
    private final Authentication authentication;
    private final Path key;
    private final Supplier<String> secret;
    private final ObjectMapper json=new ObjectMapper();
    public SshJobExchange(String host,int port,String username,String fingerprint,String command,
                          Authentication authentication,Path key,Supplier<String> secret) {
        if (host==null || !host.matches("[a-zA-Z0-9.-]+") || port<1 || port>65535
                || username==null || !username.matches("[a-zA-Z_][a-zA-Z0-9_-]{0,63}")
                || fingerprint==null || !fingerprint.matches("SHA256:[a-zA-Z0-9+/]{43}")
                || command==null || !command.matches("[a-zA-Z0-9_./-]+"))
            throw new IllegalArgumentException("SSH 目标、主机指纹或白名单命令无效");
        this.authentication=Objects.requireNonNull(authentication);
        if (authentication==Authentication.PRIVATE_KEY && (key==null || !key.isAbsolute()))
            throw new IllegalArgumentException("私钥认证须配置绝对路径");
        if (authentication==Authentication.PASSWORD && (key!=null || secret==null))
            throw new IllegalArgumentException("密码认证不可同时指定私钥");
        this.host=host; this.port=port; this.username=username; this.fingerprint=fingerprint;
        this.command=command; this.key=key; this.secret=secret;
    }
    public JobHandler.Observation exchange(RemoteJobHandler.Request request) throws Exception {
        return exchangePayload(request,1048576);
    }
    /** 协议扩展复用安全传输；请求对象经 JSON 标准输入传递，不拼接命令字符串。 */
    public JobHandler.Observation exchangePayload(Object request,int outputLimit) throws Exception {
        return exchangePayload(request,outputLimit,JobHandler.Observation.class);
    }
    public com.tiny.platform.infrastructure.scheduling.service.JobControlHandler.ControlObservation exchangeControl(JobControlExchange.Request request) throws Exception {
        return exchangePayload(request,1048576,com.tiny.platform.infrastructure.scheduling.service.JobControlHandler.ControlObservation.class);
    }
    private <T> T exchangePayload(Object request,int outputLimit,Class<T> responseType) throws Exception {
        if (outputLimit<1 || outputLimit>16*1024*1024) throw new IllegalArgumentException("响应上限无效");
        try (var client=SshClient.setUpDefaultClient()) {
            // 不读取宿主 ~/.ssh/config，不允许隐式代理、目标重写或额外身份介入。
            client.setHostConfigEntryResolver(org.apache.sshd.client.config.hosts.HostConfigEntryResolver.EMPTY);
            client.setServerKeyVerifier((session,address,publicKey)->fingerprint.equals(KeyUtils.getFingerPrint(publicKey)));
            client.setKeyIdentityProvider(org.apache.sshd.common.keyprovider.KeyIdentityProvider.EMPTY_KEYS_PROVIDER);
            client.setAgentFactory(null);
            client.setUserAuthFactories(authentication==Authentication.PASSWORD
                    ?List.of(UserAuthPasswordFactory.INSTANCE):List.of(UserAuthPublicKeyFactory.INSTANCE));
            try { client.start(); }
            catch (Exception e) { throw new SshPreSubmitException("SSH 客户端启动失败，远端命令尚未提交", e); }
            ClientSession connected;
            try { connected=client.connect(username,host,port).verify(Duration.ofSeconds(10)).getSession(); }
            catch (Exception e) { throw new SshPreSubmitException("SSH 连接失败，远端命令尚未提交",e); }
            try (var session=connected) {
                try {
                    if (authentication==Authentication.PASSWORD) session.addPasswordIdentity(Objects.requireNonNull(secret.get()));
                    else {
                        var provider=new FileKeyPairProvider(key);
                        if (secret!=null) provider.setPasswordFinder(FilePasswordProvider.of(secret.get()));
                        var keys=provider.loadKeys(session).iterator();
                        if (!keys.hasNext()) throw new IOException("无法加载指定 SSH 私钥");
                        session.addPublicKeyIdentity(keys.next());
                    }
                    session.auth().verify(Duration.ofSeconds(10));
                } catch (Exception e) { throw new SshPreSubmitException("SSH 认证失败，远端命令尚未提交",e); }
                try (var channel=session.createExecChannel(command)) {
                    var output=new LimitedOutput(outputLimit);
                    channel.setIn(new ByteArrayInputStream(json.writeValueAsBytes(request)));
                    channel.setOut(output); channel.setErr(new LimitedOutput(4096));
                    channel.open().verify(Duration.ofSeconds(10));
                    var state=channel.waitFor(EnumSet.of(ClientChannelEvent.CLOSED),Duration.ofSeconds(20));
                    if (!state.contains(ClientChannelEvent.CLOSED) || !Integer.valueOf(0).equals(channel.getExitStatus()))
                        throw new IOException("SSH 远端业务结果未确认");
                    return json.readValue(output.bytes.toByteArray(),responseType);
                }
            } finally { client.stop(); }
        }
    }
    private static final class LimitedOutput extends OutputStream {
        private final int limit;
        private final ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        private LimitedOutput(int limit) { this.limit=limit; }
        public synchronized void write(int value) throws IOException {
            if(bytes.size()>=limit) throw new IOException("SSH 输出超过限制");
            bytes.write(value);
        }
        public synchronized void write(byte[] values,int offset,int length) throws IOException {
            if(length>limit-bytes.size()) throw new IOException("SSH 输出超过限制");
            bytes.write(values,offset,length);
        }
    }
}
