import java.nio.file.*;
import java.util.*;
import tools.jackson.databind.*;

/** Revalidates the actual Java executable and complete executing classpath, not a declared version label. */
public final class ReviewedHumanGovernanceRuntime implements Runnable {
    private final Path manifest;
    private final String expectedSha;
    public ReviewedHumanGovernanceRuntime(Path manifest,String expectedSha){this.manifest=manifest;this.expectedSha=expectedSha;run();}
    @Override public void run(){try{
        byte[] bytes=WorkloadRegistrationMaintenanceCli.privateBytes(manifest);
        if(!expectedSha.matches("[a-f0-9]{64}")||!WorkloadRegistrationMaintenanceCli.sha(bytes).equals(expectedSha))throw new IllegalArgumentException("Reviewed runtime manifest changed");
        var m=new ObjectMapper().readTree(bytes);WorkloadRegistrationMaintenanceCli.exactKeys(m,Set.of("kind","javaPath","javaSha256","classpath","files"));
        if(!"HUMAN_GOVERNANCE_FROZEN_RUNTIME".equals(m.path("kind").asText()))throw new IllegalArgumentException("Reviewed frozen runtime required");
        Path javaExecutable=Path.of(ProcessHandle.current().info().command().orElseThrow()).toRealPath();
        if(!javaExecutable.toString().equals(m.path("javaPath").asText())||!WorkloadRegistrationMaintenanceCli.sha(Files.readAllBytes(javaExecutable)).equals(m.path("javaSha256").asText()))throw new IllegalArgumentException("Actual Java executable drift");
        var actual=Arrays.stream(System.getProperty("java.class.path").split(java.io.File.pathSeparator)).map(Path::of).map(Path::toAbsolutePath).map(Path::normalize).toList();
        var declared=new ArrayList<Path>();for(var p:m.path("classpath")){if(!p.isString())throw new IllegalArgumentException("Typed runtime paths required");declared.add(Path.of(p.asText()));}
        if(!actual.equals(declared)||new HashSet<>(actual).size()!=actual.size())throw new IllegalArgumentException("Actual complete classpath differs");
        var found=new TreeMap<String,String>();long total=0;
        for(var root:actual){
            rejectSymlink(root);
            List<Path> files;
            if(Files.isDirectory(root)){try(var stream=Files.walk(root)){files=stream.filter(p->!Files.isDirectory(p,LinkOption.NOFOLLOW_LINKS)).sorted().toList();}}
            else files=List.of(root);
            for(var p:files){rejectSymlink(p);if(!Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS))throw new IllegalArgumentException("Regular frozen runtime artifact required");total+=Files.size(p);if(total>2L*1024*1024*1024)throw new IllegalArgumentException("Runtime byte budget exceeded");if(found.put(p.toString(),WorkloadRegistrationMaintenanceCli.sha(Files.readAllBytes(p)))!=null)throw new IllegalArgumentException("Overlapping runtime roots");}
        }
        var expected=new TreeMap<String,String>();if(!m.path("files").isArray())throw new IllegalArgumentException("Exact runtime file inventory required");
        for(var f:m.get("files")){WorkloadRegistrationMaintenanceCli.exactKeys(f,Set.of("path","sha256"));if(expected.put(f.path("path").asText(),f.path("sha256").asText())!=null)throw new IllegalArgumentException("Duplicate runtime artifact");}
        if(!found.equals(expected))throw new IllegalArgumentException("Frozen runtime dependency drift");
    }catch(RuntimeException e){throw e;}catch(Exception e){throw new IllegalStateException("Runtime verification unavailable",e);}}
    private static void rejectSymlink(Path p){for(Path part=p;part!=null;part=part.getParent())if(Files.isSymbolicLink(part))throw new IllegalArgumentException("Symlink runtime rejected");}
}
