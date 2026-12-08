import java.nio.file.*;import java.util.*;import tools.jackson.databind.*;
/** Reads pinned actual files only; never prints or authenticates the credential and opens no database. */
public final class CleanupCredentialReadOnlyCheck {
 public static void main(String[] args)throws Exception{
  Path repo=Path.of(args[0]).toRealPath(),original=Path.of(args[1]);var json=new ObjectMapper();var command=json.readTree(WorkloadRegistrationMaintenanceCli.privateBytes(original));var entries=new ArrayList<String>();command.forEach(v->entries.add(v.asText()));int i=entries.indexOf("-classpath");if(i<0)i=entries.indexOf("-cp");var profiles=new ArrayList<Path>();for(String root:entries.get(i+1).split(java.io.File.pathSeparator)){Path file=Path.of(root).resolve("application-dev.yaml");if(Files.isRegularFile(file))profiles.add(file);}
  if(profiles.size()!=1)throw new IllegalArgumentException("Unique profile required");
  var intent=json.createObjectNode();intent.put("originalWorkingDirectory",repo.toString());intent.put("devProfileSha256",WorkloadRegistrationMaintenanceCli.sha(Files.readAllBytes(profiles.getFirst())));intent.put("devConfigurationSha256",WorkloadRegistrationMaintenanceCli.sha(WorkloadRegistrationMaintenanceCli.privateBytes(repo.resolve(".local/dev/application.yaml"))));
  Path external=repo.resolve("config/application-dev.properties");if(Files.exists(external))intent.put("externalDevPropertiesSha256",WorkloadRegistrationMaintenanceCli.sha(Files.readAllBytes(external)));
  BoundCleanupCredential.read(repo,original,intent);System.out.println("Actual dev import credential chain read successfully; no credential output or database access");
  intent.put("devConfigurationSha256","0".repeat(64));try{BoundCleanupCredential.read(repo,original,intent);throw new AssertionError("Changed configuration accepted");}catch(IllegalArgumentException expected){System.out.println("Changed configuration digest rejected");}
 }
}
