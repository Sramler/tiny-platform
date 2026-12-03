package com.tiny.platform.scheduling.starter;

import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** 部署侧 SSH 执行目标白名单；任务参数不能覆盖连接、认证或远端命令。 */
@ConfigurationProperties(prefix = "tiny.scheduling.ssh")
public class SshJobProperties {
    private boolean enabled;
    private Map<String, Target> targets = Map.of();

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public Map<String, Target> getTargets() { return targets; }
    public void setTargets(Map<String, Target> targets) { this.targets = targets == null ? Map.of() : targets; }

    public static class Target {
        private String connectionFile;
        private String host;
        private int port = 22;
        private String username;
        private String fingerprint;
        private String authentication = "PRIVATE_KEY";
        private String keyPath;
        private String passwordEnv;
        private String command;
        private List<String> scopes = List.of();
        private List<String> allowedParameters = List.of();
        private String resultMode = "SYNC";
        private boolean queryable;
        private boolean cancellable;

        public String getConnectionFile() { return connectionFile; }
        public void setConnectionFile(String value) { connectionFile = value; }
        public String getHost() { return host; }
        public void setHost(String value) { host = value; }
        public int getPort() { return port; }
        public void setPort(int value) { port = value; }
        public String getUsername() { return username; }
        public void setUsername(String value) { username = value; }
        public String getFingerprint() { return fingerprint; }
        public void setFingerprint(String value) { fingerprint = value; }
        public String getAuthentication() { return authentication; }
        public void setAuthentication(String value) { authentication = value; }
        public String getKeyPath() { return keyPath; }
        public void setKeyPath(String value) { keyPath = value; }
        public String getPasswordEnv() { return passwordEnv; }
        public void setPasswordEnv(String value) { passwordEnv = value; }
        public String getCommand() { return command; }
        public void setCommand(String value) { command = value; }
        public List<String> getScopes() { return scopes; }
        public void setScopes(List<String> value) { scopes = value == null ? List.of() : value; }
        public List<String> getAllowedParameters() { return allowedParameters; }
        public void setAllowedParameters(List<String> value) { allowedParameters = value == null ? List.of() : value; }
        public String getResultMode() { return resultMode; }
        public void setResultMode(String value) { resultMode = value; }
        public boolean isQueryable() { return queryable; }
        public void setQueryable(boolean value) { queryable = value; }
        public boolean isCancellable() { return cancellable; }
        public void setCancellable(boolean value) { cancellable = value; }
    }
}
