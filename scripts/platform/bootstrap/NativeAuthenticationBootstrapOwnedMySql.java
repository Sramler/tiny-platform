import java.nio.file.*;import java.util.*;import org.springframework.jdbc.core.JdbcTemplate;import org.springframework.jdbc.datasource.DriverManagerDataSource;import org.springframework.core.io.DefaultResourceLoader;import liquibase.integration.spring.SpringLiquibase;
class NativeAuthenticationBootstrapOwnedMySql {
 static void require(boolean condition,String label){if(!condition)throw new AssertionError(label);}
 static void run(String database,String user,String password,String scope,String command,String secret,boolean ok)throws Exception {run(database,user,password,scope,command,secret,"",ok);}
 static void run(String database,String user,String password,String scope,String command,String secret,String totp,boolean ok)throws Exception {var p=new ProcessBuilder("bash","scripts/platform/bootstrap/run-native-authentication-bootstrap.sh");var e=p.environment();e.put("DB_NAME",database);e.put("DB_HOST",System.getenv().getOrDefault("DB_HOST","127.0.0.1"));e.put("DB_PORT",System.getenv().getOrDefault("DB_PORT","3306"));e.put("DB_USER",user);e.put("DB_PASSWORD",password);e.put("BOOTSTRAP_SCOPE",scope);e.put("BOOTSTRAP_COMMAND_ID",command);e.put("BOOTSTRAP_USERNAME","owned-native-bootstrap");e.put("BOOTSTRAP_USER_CODE","owned-native-bootstrap");e.put("BOOTSTRAP_PASSWORD",secret);e.put("BOOTSTRAP_PASSWORD_ENCODED","");e.put("BOOTSTRAP_TOTP_SECRET",totp);e.put("BOOTSTRAP_CREATE_IDENTITY","true");e.put("BOOTSTRAP_TENANT_CODE","owned-bootstrap-target");e.put("BOOTSTRAP_CREATE_MEMBERSHIP","true");var child=p.inheritIO().start();require((child.waitFor()==0)==ok,"bootstrap outcome");}
 public static void main(String[] args)throws Exception {var script=Path.of("scripts/platform/bootstrap/NativeAuthenticationBootstrap.java");byte[] originalScript=Files.readAllBytes(script);String password=System.getenv("DB_PASSWORD"),user=System.getenv().getOrDefault("DB_USER","root");String base="jdbc:mysql://"+System.getenv().getOrDefault("DB_HOST","127.0.0.1")+":"+System.getenv().getOrDefault("DB_PORT","3306")+"/",opts="?allowPublicKeyRetrieval=true&useSSL=false&serverTimezone=UTC";var admin=new JdbcTemplate(new DriverManagerDataSource(base+opts,user,password));String database="tp_pbac_"+UUID.randomUUID().toString().replace("-","");admin.execute("CREATE DATABASE `"+database+"`");try{var source=new DriverManagerDataSource(base+database+opts,user,password);var jdbc=new JdbcTemplate(source);
        Path root=Path.of("").toAbsolutePath();while(root!=null&&!Files.isRegularFile(root.resolve("tiny-platform-boot/src/main/resources/db/changelog/db.changelog-master.yaml")))root=root.getParent();if(root==null)throw new IllegalStateException("Actual platform migration master required");final Path resources=root.resolve("tiny-platform-boot/src/main/resources");
        // Resolve the complete authoritative master from real source resources, including optional modules
        // which this deliberately minimal standalone application does not depend on at runtime.
        List<Path> resourceRoots=new ArrayList<>();resourceRoots.add(resources);
        try(var modules=Files.list(root)) {
            for(Path module:modules.filter(Files::isDirectory).filter(path->path.getFileName().toString().startsWith("tiny-")).sorted().toList()) {
                Path direct=module.resolve("src/main/resources");if(Files.isDirectory(direct)&&!direct.equals(resources))resourceRoots.add(direct);
                try(var children=Files.list(module)) {
                    for(Path child:children.filter(Files::isDirectory).filter(path->path.getFileName().toString().startsWith("tiny-")).sorted().toList()) {
                        Path nested=child.resolve("src/main/resources");if(Files.isDirectory(nested))resourceRoots.add(nested);
                    }
                }
            }
        }
        List<java.net.URL> resourceUrls=new ArrayList<>();for(Path resourceRoot:resourceRoots)resourceUrls.add(resourceRoot.toUri().toURL());
        // SpringResourceAccessor uses getResources as well as getResource. Platform-owned resources
        // take precedence; ambiguous resources from other modules remain visible and fail validation.
        try(var authorityResources=new java.net.URLClassLoader(resourceUrls.toArray(java.net.URL[]::new),NativeAuthenticationBootstrapOwnedMySql.class.getClassLoader()){
            private List<java.net.URL> actualResources(String name)throws java.io.IOException {
                String relative=name.startsWith("/")?name.substring(1):name;List<java.net.URL> found=new ArrayList<>();
                for(Path resourceRoot:resourceRoots) {
                    Path candidate=resourceRoot.resolve(relative).normalize();
                    if(!candidate.startsWith(resourceRoot))throw new java.io.IOException("Resource escapes its source root");
                    if(Files.exists(candidate)) {found.add(candidate.toUri().toURL());if(resourceRoot.equals(resources))break;}
                }
                return found;
            }
            @Override public java.net.URL getResource(String name){try{var found=actualResources(name);if(found.size()>1)throw new IllegalStateException("Ambiguous authoritative resource: "+name);return found.isEmpty()?super.getResource(name):found.getFirst();}catch(java.io.IOException invalid){throw new IllegalStateException(invalid);}}
            @Override public java.util.Enumeration<java.net.URL> getResources(String name)throws java.io.IOException {var found=actualResources(name);return found.isEmpty()?super.getResources(name):Collections.enumeration(found);}
        }){
            var migration=new SpringLiquibase();migration.setDataSource(source);migration.setResourceLoader(new DefaultResourceLoader(authorityResources));migration.setChangeLog("classpath:db/changelog/db.changelog-master.yaml");migration.afterPropertiesSet();
        }

 jdbc.update("INSERT INTO tenant(code,name,enabled,lifecycle_status) VALUES('owned-bootstrap-target','Owned bootstrap',TRUE,'ACTIVE')");
 String command=UUID.randomUUID().toString();run(database,user,password,"PLATFORM",command,"owned-secret-one",true);
 long subject=jdbc.queryForObject("SELECT id FROM `user` WHERE username='owned-native-bootstrap'",Long.class);
 long tenant=jdbc.queryForObject("SELECT id FROM tenant WHERE code='owned-bootstrap-target'",Long.class);
 long generation=jdbc.queryForObject("SELECT credential_generation FROM user_auth_credential WHERE user_id=? AND realm_key='PLATFORM'",Long.class,subject);
 long version=jdbc.queryForObject("SELECT token_version FROM user_token_security_state WHERE user_id=? AND scope_type='PLATFORM'",Long.class,subject);
 run(database,user,password,"PLATFORM",command,"owned-secret-one",true);
 require(jdbc.queryForObject("SELECT credential_generation FROM user_auth_credential WHERE user_id=? AND realm_key='PLATFORM'",Long.class,subject)==generation,"replay generation");
 require(jdbc.queryForObject("SELECT token_version FROM user_token_security_state WHERE user_id=? AND scope_type='PLATFORM'",Long.class,subject)==version,"replay strong version");
 run(database,user,password,"PLATFORM",command,"different-secret",false);
 run(database,user,password,"TENANT",UUID.randomUUID().toString(),"tenant-secret",true);
 require(jdbc.queryForObject("SELECT COUNT(*) FROM user_auth_credential WHERE user_id=? AND realm_type='GLOBAL'",Long.class,subject)==0,"no GLOBAL material");
 require(jdbc.queryForObject("SELECT COUNT(*) FROM user_auth_scope_policy p JOIN user_auth_credential c ON c.id=p.credential_id WHERE c.user_id=? AND (p.scope_type='GLOBAL' OR p.scope_type<>c.realm_type)",Long.class,subject)==0,"no foreign policy");
 require(jdbc.queryForObject("SELECT COUNT(*) FROM tenant_user WHERE user_id=? AND tenant_id=?",Long.class,subject,tenant)==1,"platform preserved tenant membership");
 run(database,user,password,"PLATFORM",UUID.randomUUID().toString(),"new-platform-secret",true);
 require(jdbc.queryForObject("SELECT COUNT(*) FROM tenant_user WHERE user_id=? AND tenant_id=?",Long.class,subject,tenant)==1,"no destructive member cleanup");
 require(jdbc.queryForObject("SELECT COUNT(*) FROM role_assignment WHERE principal_type='USER' AND principal_id=?",Long.class,subject)==0,"no default business grants");

 var verifier=new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcCredentialRealmVerifier(source,java.time.Clock.systemUTC(),java.time.ZoneOffset.UTC,org.springframework.security.crypto.factory.PasswordEncoderFactories.createDelegatingPasswordEncoder()::matches,3,java.time.Duration.ofMinutes(15));
 verifier.verifyFreshPassword(subject,new com.tiny.platform.identityaccess.application.port.ActiveScopeCredentialAcceptance.Target("PLATFORM",null,null),"new-platform-secret",java.time.Instant.now().plusSeconds(300));
 verifier.verifyFreshPassword(subject,new com.tiny.platform.identityaccess.application.port.ActiveScopeCredentialAcceptance.Target("TENANT",tenant,tenant),"tenant-secret",java.time.Instant.now().plusSeconds(300));
 boolean wrong=false;try{verifier.verifyFreshPassword(subject,new com.tiny.platform.identityaccess.application.port.ActiveScopeCredentialAcceptance.Target("TENANT",tenant,tenant),"new-platform-secret",java.time.Instant.now().plusSeconds(300));}catch(com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected expected){wrong=true;}require(wrong,"platform password cannot enter tenant realm");
 // Verify both original public script entry points against the same owned full schema.
 for(String entry:List.of("scripts/platform/ensure-platform-admin.sh","scripts/platform/e2e/ensure-scheduling-e2e-auth.sh")){
   var pb=new ProcessBuilder("bash",entry);var e=pb.environment();e.put("DB_HOST",System.getenv().getOrDefault("DB_HOST","127.0.0.1"));e.put("DB_PORT",System.getenv().getOrDefault("DB_PORT","3306"));e.put("DB_NAME",database);e.put("DB_USER",user);e.put("DB_PASSWORD",password);e.put("PLATFORM_TENANT_CODE","owned-bootstrap-target");e.put("PLATFORM_ADMIN_USERNAME","owned-native-bootstrap");e.put("E2E_PLATFORM_PASSWORD","new-platform-secret");e.put("PLATFORM_ADMIN_PASSWORD_BCRYPT","");e.put("E2E_USERNAME","owned-native-bootstrap");e.put("E2E_PASSWORD","tenant-secret");e.put("E2E_TENANT_CODE","owned-bootstrap-target");e.put("E2E_TOTP_SECRET","JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP");e.put("E2E_DB_NAME",database);e.put("E2E_DB_PASSWORD",password);e.put("E2E_PLATFORM_USERNAME","");e.put("E2E_USERNAME_BIND","");e.put("E2E_USERNAME_READONLY","");require(pb.inheritIO().start().waitFor()==0,"original entry point");
 }
 require(jdbc.queryForObject("SELECT COUNT(*) FROM user_auth_credential WHERE user_id=? AND realm_key=? AND authentication_type='TOTP' AND JSON_EXTRACT(authentication_configuration,'$.activated')=true",Long.class,subject,"TENANT:"+tenant)==1,"exact activated E2E TOTP");
 require(jdbc.queryForObject("SELECT COUNT(*) FROM role_assignment WHERE principal_type='USER' AND principal_id=?",Long.class,subject)==0,"entry point no role grant");

 String totpReplay=UUID.randomUUID().toString();run(database,user,password,"TENANT",totpReplay,"tenant-secret","JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP",true);run(database,user,password,"TENANT",totpReplay,"tenant-secret","JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP",true);run(database,user,password,"TENANT",totpReplay,"tenant-secret","",false);
 String secret="JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP";var generator=new com.eatthepath.otp.TimeBasedOneTimePasswordGenerator();String code=String.format(java.util.Locale.ROOT,"%06d",generator.generateOneTimePassword(new javax.crypto.spec.SecretKeySpec(new org.apache.commons.codec.binary.Base32().decode(secret),generator.getAlgorithm()),java.time.Instant.now()));
 var target=new com.tiny.platform.identityaccess.application.port.ActiveScopeCredentialAcceptance.Target("TENANT",tenant,tenant);
 var passwordProof=verifier.verifyFreshPassword(subject,target,"tenant-secret",java.time.Instant.now().plusSeconds(300));
 var totpVerifier=new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcCredentialTotpVerifier(source,java.time.Clock.systemUTC(),java.time.ZoneOffset.UTC,new com.tiny.platform.core.oauth.security.TotpService()::verify,3,java.time.Duration.ofMinutes(5),java.time.Duration.ofMinutes(15));
 var totpProof=totpVerifier.verify(passwordProof,target,code,java.time.Instant.now().plusSeconds(300));require(totpProof.realm().kind()==com.tiny.platform.identityaccess.application.model.CredentialRealmProof.Kind.TENANT,"native TOTP realm");
 long originalGeneration=jdbc.queryForObject("SELECT credential_generation FROM user_auth_credential WHERE user_id=? AND realm_key=? AND authentication_type='PASSWORD'",Long.class,subject,"TENANT:"+tenant);
 jdbc.update("UPDATE user_auth_scope_policy p JOIN user_auth_credential c ON c.id=p.credential_id SET p.is_method_enabled=FALSE WHERE c.user_id=? AND c.realm_key=? AND c.authentication_type='PASSWORD'",subject,"TENANT:"+tenant);
 run(database,user,password,"TENANT",UUID.randomUUID().toString(),"not-allowed-reset",false);
 require(jdbc.queryForObject("SELECT credential_generation FROM user_auth_credential WHERE user_id=? AND realm_key=? AND authentication_type='PASSWORD'",Long.class,subject,"TENANT:"+tenant)==originalGeneration,"disabled policy resets rollback");
 require(java.util.Arrays.equals(originalScript,Files.readAllBytes(script)),"bootstrap script changed during verification");
 System.out.println("Owned full-master bootstrap PASS: replay, command conflict, exact realms, preserved membership, zero business grants");
 }finally{admin.execute("DROP DATABASE `"+database+"`");}}
}
