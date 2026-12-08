import java.nio.file.*;
import java.util.*;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.ByteArrayResource;
import tools.jackson.databind.*;
/** Reads the actual dev import chain. No caller-supplied secret, identity or arbitrary config path. */
public final class BoundCleanupCredential {
 static final String KEY="tiny.pbac.workloads.demo-generator.credential";
 public static String read(Path repo,Path original,JsonNode intent)throws Exception{
  return read(repo,original,intent,"demo-generator");
 }
 public static String read(Path repo,Path original,JsonNode intent,String workload)throws Exception{
  String key=switch(workload){case "demo-generator"->KEY;case "export-worker"->"tiny.pbac.workloads.export-worker.credential";default->throw new IllegalArgumentException("Reviewed cleanup workload required");};
  String envKey=key.replaceAll("[_.-]","").toUpperCase(Locale.ROOT);
  if(!repo.toRealPath().toString().equals(intent.path("originalWorkingDirectory").asText())||!Path.of("").toRealPath().equals(repo.toRealPath()))throw new IllegalArgumentException("Original relative import working directory required");
  JsonNode args=new ObjectMapper().readTree(WorkloadRegistrationMaintenanceCli.privateBytes(original));
  List<String> command=new ArrayList<>();args.forEach(a->command.add(a.asText()));
  validateLaunch(command,key);
  for(String name:System.getenv().keySet()){
   String normalized=name.replaceAll("[_.-]","").toUpperCase(Locale.ROOT);
   if(normalized.startsWith("SPRINGCONFIG")||normalized.startsWith("SPRINGPROFILES")||normalized.equals("SPRINGAPPLICATIONJSON")||normalized.equals(envKey)||Set.of("JAVATOOLOPTIONS","JDKJAVAOPTIONS","JAVAOPTIONS").contains(normalized))throw new IllegalArgumentException("Unbound runtime environment override");
  }
  for(String name:System.getProperties().stringPropertyNames())if(name.equals(key)||name.startsWith("spring.config.")||name.equals("spring.application.json")||name.startsWith("spring.profiles."))throw new IllegalArgumentException("Unbound maintenance JVM property override");
  for(String filename:List.of("application.yaml","application.yml","application.properties","application-dev.yaml","application-dev.yml","application-dev.properties")){
   if(Files.exists(repo.resolve(filename))||(!filename.equals("application-dev.properties")&&Files.exists(repo.resolve("config").resolve(filename))))throw new IllegalArgumentException("Additional default external configuration requires review");
  }
  validateExternalDevProperties(repo.resolve("config/application-dev.properties"),intent);
  int i=command.indexOf("-classpath");if(i<0)i=command.indexOf("-cp");if(i<0||i+1>=command.size())throw new IllegalArgumentException("Original full classpath required");
  List<Path> profiles=new ArrayList<>();for(String root:command.get(i+1).split(java.io.File.pathSeparator)){Path p=Path.of(root).resolve("application-dev.yaml");if(Files.isRegularFile(p))profiles.add(p.toRealPath());}
  if(profiles.size()!=1)throw new IllegalArgumentException("Unique actual dev resource required");
  Path profile=profiles.getFirst(),config=repo.toRealPath().resolve(".local/dev/application.yaml");
  byte[] profileBytes=Files.readAllBytes(profile),configBytes=WorkloadRegistrationMaintenanceCli.privateBytes(config);
  if(!WorkloadRegistrationMaintenanceCli.sha(profileBytes).equals(intent.path("devProfileSha256").asText())||!WorkloadRegistrationMaintenanceCli.sha(configBytes).equals(intent.path("devConfigurationSha256").asText()))throw new IllegalArgumentException("Original runtime configuration changed");
  Properties base=yaml(profileBytes);if(!"optional:file:./.local/dev/application.yaml".equals(base.getProperty("spring.config.import")))throw new IllegalArgumentException("Exact original import chain required");
  if(new String(configBytes,java.nio.charset.StandardCharsets.UTF_8).matches("(?s).*\n---[ \t]*(?:\r?\n|$).*"))throw new IllegalArgumentException("Conditional multi-document credential configuration requires review");
  Properties properties=yaml(configBytes);
  for(String k:properties.stringPropertyNames())if(k.startsWith("spring.config.")||k.startsWith("spring.profiles."))throw new IllegalArgumentException("Nested configuration overrides require independent review");
  String secret=properties.getProperty(key);validate(secret);return secret;
 }
 static void validateExternalDevProperties(Path file,JsonNode intent)throws Exception{
  if(!Files.exists(file,LinkOption.NOFOLLOW_LINKS)){
   if(intent.has("externalDevPropertiesSha256"))throw new IllegalArgumentException("Reviewed external dev properties missing");
   return;
  }
  if(Files.isSymbolicLink(file)||!Files.isRegularFile(file))throw new IllegalArgumentException("Regular reviewed dev properties required");
  byte[] bytes=Files.readAllBytes(file);
  if(!WorkloadRegistrationMaintenanceCli.sha(bytes).equals(intent.path("externalDevPropertiesSha256").asText()))
   throw new IllegalArgumentException("Exact external dev properties digest required");
  var properties=new Properties();
  properties.load(new java.io.ByteArrayInputStream(bytes));
  var allowed=Set.of("tiny.numbering.grpc.enabled","tiny.numbering.grpc.issuer","spring.grpc.server.address",
    "spring.grpc.server.port","spring.grpc.server.inbound.metadata.max-size");
  if(!allowed.containsAll(properties.stringPropertyNames()))
   throw new IllegalArgumentException("External dev properties contain unreviewed keys");
 }
 static void validateLaunch(List<String> command,String key){
  var profiles=command.stream().filter(v->v.startsWith("-Dspring.profiles.active=")||v.startsWith("--spring.profiles.active=")).toList();
  if(profiles.size()!=1||!Set.of("-Dspring.profiles.active=dev","--spring.profiles.active=dev").contains(profiles.getFirst()))
   throw new IllegalArgumentException("Original dev profile required");
  for(String a:command){
   if(a.startsWith("--")&&!Set.of("--spring.profiles.active=dev","--server.port=9000").contains(a)
     ||a.startsWith("-Dspring.config")||a.startsWith("-Duser.dir=")||a.contains(key))
    throw new IllegalArgumentException("Unexpected overriding runtime configuration");
  }
 }
 static Properties yaml(byte[] bytes){var yaml=new YamlPropertiesFactoryBean();yaml.setResources(new ByteArrayResource(bytes));return Objects.requireNonNull(yaml.getObject());}
 static void validate(String secret){if(secret==null||secret.length()<32||secret.length()>4096||secret.contains("${"))throw new IllegalArgumentException("Literal registered runtime credential required");}
}
