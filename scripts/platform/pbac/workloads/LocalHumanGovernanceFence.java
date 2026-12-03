import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.regex.*;
import java.sql.Connection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import tools.jackson.databind.*;

/** Actual local-dev maintenance authority; never impersonates a cluster or issues authentication. */
public final class LocalHumanGovernanceFence implements ReviewedHumanWorkloadGovernance.LiveFence {
    private final JdbcTemplate jdbc;
    private final Path repo, intentPath, freezePath, commandPath;
    private final byte[] intentBytes, freezeBytes, commandBytes;
    private final JsonNode intent, freeze;
    private final long connectionId;
    private final Runnable runtimeRecheck;
    private final java.util.function.Supplier<String> registryVersion;
    private final ReviewedWorkloadRegistration.TargetBinding target;
    private static final ObjectMapper JSON=new ObjectMapper();

    public LocalHumanGovernanceFence(Connection connection, Path repo, Path intentPath, Path freezePath,
            Path originalCommand, Runnable runtimeRecheck, java.util.function.Supplier<String> registryVersion) throws Exception {
        this.jdbc=new JdbcTemplate(new SingleConnectionDataSource(connection,true));
        this.repo=repo.toRealPath();this.intentPath=intentPath;this.freezePath=freezePath;this.commandPath=originalCommand;
        this.intentBytes=WorkloadRegistrationMaintenanceCli.privateBytes(intentPath);
        this.freezeBytes=WorkloadRegistrationMaintenanceCli.privateBytes(freezePath);
        this.commandBytes=WorkloadRegistrationMaintenanceCli.privateBytes(originalCommand);
        this.intent=JSON.readTree(intentBytes);this.freeze=JSON.readTree(freezeBytes);
        this.runtimeRecheck=Objects.requireNonNull(runtimeRecheck);this.registryVersion=Objects.requireNonNull(registryVersion);
        validateFreeze(freeze,Instant.now());
        if(!"local-dev".equals(intent.path("binding").path("environment").asText())
                ||!sha(freezeBytes).equals(intent.path("binding").path("writerFreezeSha256").asText())
                ||!sha(commandBytes).equals(intent.path("originalCommandSha256").asText())
                ||!this.repo.toString().equals(intent.path("repositoryPath").asText())) throw new IllegalArgumentException("Exact local deployment evidence required");
        var original=JSON.readTree(commandBytes);
        if(!original.isArray()||original.size()<2||!original.toString().contains("TinyPlatformBootApplication"))
            throw new IllegalArgumentException("Reviewed original application launch command required");
        this.target=WorkloadRegistrationMaintenanceCli.binding(intent.get("binding"));
        this.connectionId=Objects.requireNonNull(jdbc.queryForObject("SELECT CONNECTION_ID()",Long.class));
        recheck();
    }
    @Override public ReviewedHumanWorkloadGovernance.LiveState recheck() {
        try {
            if(!Arrays.equals(intentBytes,WorkloadRegistrationMaintenanceCli.privateBytes(intentPath))
                    ||!Arrays.equals(freezeBytes,WorkloadRegistrationMaintenanceCli.privateBytes(freezePath))
                    ||!Arrays.equals(commandBytes,WorkloadRegistrationMaintenanceCli.privateBytes(commandPath)))
                throw new IllegalStateException("Reviewed maintenance evidence changed");
            validateFreeze(freeze,Instant.now());runtimeRecheck.run();
            String uid=command(List.of("/usr/bin/id","-u")), user=command(List.of("/usr/bin/id","-un"));
            String host=hostUuid(command(List.of("/usr/sbin/ioreg","-rd1","-c","IOPlatformExpertDevice")));
            String deployment=sha((host+"\n"+repo+"\n"+sha(commandBytes)).getBytes(StandardCharsets.UTF_8));
            if(!("local-dev:"+uid).equals(target.namespace())||!deployment.equals(target.deploymentUid())
                    ||!(uid+":"+user+"@"+host).equals(target.operatorIdentity()))
                throw new IllegalStateException("Actual local operator or deployment changed");
            String processes=command(List.of("/bin/ps","-axo","pid=,command="));
            if(processes.isBlank())throw new IllegalStateException("Writer process inventory unavailable");
            for(String line:processes.lines().toList()) {
                var parts=line.trim().split("\\s+",2);
                if(parts.length!=2||!parts[0].matches("[0-9]+"))throw new IllegalStateException("Invalid process inventory");
                if(Long.parseLong(parts[0])==ProcessHandle.current().pid())continue;
                for(var writer:freeze.get("writerEntrances"))if(parts[1].contains(writer.get("processMarker").asText()))
                    throw new IllegalStateException("Reviewed writer is still running");
            }
            for(var writer:freeze.get("writerEntrances"))for(var port:writer.get("ports")) {
                var result=run(List.of("/usr/sbin/lsof","-nP","-iTCP:"+port.intValue(),"-sTCP:LISTEN"));
                if(result.exit()!=1||!result.output().isBlank())throw new IllegalStateException("Writer port is listening or cannot be inspected");
            }
            if(connectionId!=jdbc.queryForObject("SELECT CONNECTION_ID()",Long.class)
                    ||!target.database().equals(jdbc.queryForObject("SELECT DATABASE()",String.class))
                    ||!target.serverUuid().equals(jdbc.queryForObject("SELECT @@server_uuid",String.class)))
                throw new IllegalStateException("Maintenance physical connection changed");
            Long processPrivilege=jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.USER_PRIVILEGES WHERE GRANTEE=CONCAT(QUOTE(SUBSTRING_INDEX(CURRENT_USER(),'@',1)),'@',QUOTE(SUBSTRING_INDEX(CURRENT_USER(),'@',-1))) AND PRIVILEGE_TYPE IN ('PROCESS','EVENT','TRIGGER')",Long.class);
            if(processPrivilege==null||processPrivilege!=3)throw new IllegalStateException("Complete process, event and trigger visibility required for writer drain");
            Long others=jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.PROCESSLIST WHERE ID<>? AND COMMAND<>'Daemon'",Long.class,connectionId);
            if(others==null||others!=0)throw new IllegalStateException("Server has undrained client sessions; qualified cross-database writers cannot be excluded");
            Long events=jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.EVENTS WHERE STATUS='ENABLED'",Long.class);
            if(events==null||events!=0)throw new IllegalStateException("Enabled database events remain independent writers");
            var head=jdbc.queryForMap("SELECT h.epoch,r.digest FROM pbac_policy_head h JOIN pbac_policy_release r ON r.epoch=h.epoch WHERE h.id=1");
            if(((Number)head.get("epoch")).longValue()!=target.headEpoch()||!target.headDigest().equals(head.get("digest")))
                throw new IllegalStateException("Published policy changed");
            String current=registryVersion.get();
            if(!current.equals(intent.path("registryVersion").asText()))throw new IllegalStateException("Current registry changed");
            return new ReviewedHumanWorkloadGovernance.LiveState(target,intent.path("runtimeSha256").asText(),current);
        } catch(RuntimeException e){throw e;} catch(Exception e){throw new IllegalStateException("Local maintenance fence unavailable",e);}
    }
    static String[] processLine(String line){var parts=line.trim().split("\\s+",2);if(parts.length!=2||!parts[0].matches("[0-9]+")||parts[1].isBlank())throw new IllegalStateException("Invalid process inventory");return parts;}
    static void validateFreeze(JsonNode f,Instant now) {
        WorkloadRegistrationMaintenanceCli.exactKeys(f,Set.of("kind","validUntil","allWriterEntrancesDeclared","databaseSessionDrain","writerEntrances"));
        if(!"LOCAL_DEV_WRITERS_FROZEN".equals(f.path("kind").asText())||!f.path("allWriterEntrancesDeclared").isBoolean()
                ||!f.path("allWriterEntrancesDeclared").booleanValue()||!"NO_OTHER_TARGET_DATABASE_SESSIONS".equals(f.path("databaseSessionDrain").asText())
                ||!now.isBefore(Instant.parse(f.path("validUntil").asText())))throw new IllegalArgumentException("Explicit unexpired all-writer freeze required");
        var writers=f.get("writerEntrances");var names=new HashSet<String>();boolean app=false;
        if(writers==null||!writers.isArray()||writers.isEmpty()||writers.size()>64)throw new IllegalArgumentException("Bounded writer entrance inventory required");
        for(var w:writers) {
            WorkloadRegistrationMaintenanceCli.exactKeys(w,Set.of("name","processMarker","ports"));
            if(!w.path("name").isString()||w.path("name").asText().isBlank()||!names.add(w.path("name").asText())
                    ||!w.path("processMarker").isString()||w.path("processMarker").asText().isBlank()||!w.path("ports").isArray())
                throw new IllegalArgumentException("Exact named writer and process marker required");
            if(w.path("processMarker").asText().equals("TinyPlatformBootApplication"))app=true;
            var ports=new HashSet<Integer>();for(var p:w.get("ports"))if(!p.isIntegralNumber()||!p.canConvertToInt()||p.intValue()<1||p.intValue()>65535||!ports.add(p.intValue()))throw new IllegalArgumentException("Unique valid writer ports required");
        }
        if(!app)throw new IllegalArgumentException("Original application writer must be declared");
    }
    static String hostUuid(String output){var m=Pattern.compile("\\\"IOPlatformUUID\\\"\\s*=\\s*\\\"([A-Fa-f0-9-]{36})\\\"").matcher(output);if(!m.find())throw new IllegalStateException("Actual host UUID unavailable");String result=m.group(1).toLowerCase(Locale.ROOT);if(m.find())throw new IllegalStateException("Ambiguous host UUID");return result;}
    private record Output(int exit,String output){}
    private static Output run(List<String> args)throws Exception{
        Process p=new ProcessBuilder(args).redirectErrorStream(true).start();
        var drain=new java.util.concurrent.FutureTask<byte[]>(()->p.getInputStream().readNBytes(4*1024*1024+1));
        Thread.ofVirtual().start(drain);
        try {if(!p.waitFor(10,java.util.concurrent.TimeUnit.SECONDS))throw new IllegalStateException("Local inventory timeout");byte[] bytes=drain.get(1,java.util.concurrent.TimeUnit.SECONDS);if(bytes.length>4*1024*1024)throw new IllegalStateException("Local inventory budget exceeded");return new Output(p.exitValue(),new String(bytes,StandardCharsets.UTF_8).trim());}
        finally{if(p.isAlive())p.destroyForcibly();drain.cancel(true);}
    }
    private static String command(List<String> args)throws Exception{var out=run(args);if(out.exit()!=0)throw new IllegalStateException("Local inventory command failed");return out.output();}
    private static String sha(byte[] bytes)throws Exception{return WorkloadRegistrationMaintenanceCli.sha(bytes);}
}
