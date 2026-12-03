package com.tiny.platform.infrastructure.scheduling.executor.transport;

import org.apache.sshd.server.SshServer;
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider;
import org.apache.sshd.server.command.Command;
import org.apache.sshd.server.channel.ChannelSession;
import org.apache.sshd.server.Environment;
import org.apache.sshd.server.ExitCallback;
import org.apache.sshd.common.config.keys.KeyUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.io.*;
import java.util.Map;
import com.tiny.platform.infrastructure.scheduling.service.JobHandler;
import static org.junit.jupiter.api.Assertions.*;

/** 临时 SSH 服务验证密码认证与主机身份校验，结束时关闭服务并回收临时密钥。 */
class SshJobExchangeTest {
    @TempDir Path directory;
    @Test void unavailableEndpointIsKnownToHaveNoSubmittedCommand() throws Exception {
        int closedPort;
        try (var reserved = new java.net.ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress())) {
            closedPort = reserved.getLocalPort();
        }
        var transport = new SshJobExchange("127.0.0.1", closedPort, "worker", "SHA256:" + "a".repeat(43),
                "tiny-job-verify", SshJobExchange.Authentication.PASSWORD, null, () -> "unused");
        assertThrows(SshPreSubmitException.class, () -> transport.exchangePayload(Map.of(), 1024));
    }
    @Test void passwordLoginRequiresPinnedHostAndReturnsActualResult() throws Exception {
        var server=SshServer.setUpDefaultServer();
        var keys=new SimpleGeneratorHostKeyProvider(directory.resolve("host.key"));
        keys.setAlgorithm("RSA");
        var generator=java.security.KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        var identity=generator.generateKeyPair();
        Path privateKey=directory.resolve("client.key");
        try(var output=java.nio.file.Files.newOutputStream(privateKey)) {
            org.apache.sshd.common.config.keys.writer.openssh.OpenSSHKeyPairResourceWriter.INSTANCE.writePrivateKey(identity,"test",null,output);
        }
        server.setHost("127.0.0.1");server.setPort(0);server.setKeyPairProvider(keys);
        String password=java.util.UUID.randomUUID().toString();
        server.setPasswordAuthenticator((user,provided,session)->user.equals("worker") && provided.equals(password));
        server.setPublickeyAuthenticator((user,key,session)->user.equals("worker") && KeyUtils.compareKeys(identity.getPublic(),key));
        server.setCommandFactory((session,command)->new Command() {
            private OutputStream out;
            private ExitCallback callback;
            public void setInputStream(InputStream in) {}
            public void setOutputStream(OutputStream out) { this.out=out; }
            public void setErrorStream(OutputStream err) {}
            public void setExitCallback(ExitCallback callback) { this.callback=callback; }
            public void start(ChannelSession channel,Environment environment) throws IOException {
                if(!command.equals("job-agent")) {callback.onExit(1);return;}
                out.write("{\"phase\":\"SUCCESS\",\"remoteId\":\"r-1\",\"result\":100,\"errorCode\":null}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
                out.flush();callback.onExit(0);
            }
            public void destroy(ChannelSession channel) {}
        });
        server.start();
        try {
            String fingerprint=KeyUtils.getFingerPrint(keys.loadKeys(null).iterator().next().getPublic());
            var transport=new SshJobExchange("127.0.0.1",server.getPort(),"worker",fingerprint,"job-agent",SshJobExchange.Authentication.PASSWORD,null,()->password);
            var result=transport.exchange(new RemoteJobHandler.Request("submit",1L,1,null,"job:1:1",null,Map.of(),Map.of(),null,Map.of()));
            assertEquals(JobHandler.Phase.SUCCESS,result.phase());assertEquals(100,result.result());
            var publicKeyTransport=new SshJobExchange("127.0.0.1",server.getPort(),"worker",fingerprint,"job-agent",SshJobExchange.Authentication.PRIVATE_KEY,privateKey,null);
            assertEquals(JobHandler.Phase.SUCCESS,publicKeyTransport.exchangePayload(Map.of(),1024).phase());
            var wrongHost=new SshJobExchange("127.0.0.1",server.getPort(),"worker","SHA256:"+"a".repeat(43),"job-agent",SshJobExchange.Authentication.PASSWORD,null,()->password);
            assertThrows(IOException.class,()->wrongHost.exchangePayload(Map.of(),1024));
        } finally {server.stop(true);}
    }
}
