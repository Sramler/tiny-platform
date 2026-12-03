import java.nio.file.*;import java.util.*;import org.springframework.jdbc.core.JdbcTemplate;import org.springframework.jdbc.datasource.DriverManagerDataSource;import org.springframework.core.io.DefaultResourceLoader;import liquibase.integration.spring.SpringLiquibase;
class AtomicConversionOwnedMySql {
 static void require(boolean condition,String label){if(!condition)throw new AssertionError(label);}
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
        try(var authorityResources=new java.net.URLClassLoader(resourceUrls.toArray(java.net.URL[]::new),AtomicConversionOwnedMySql.class.getClassLoader()){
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
            var migration=new SpringLiquibase();migration.setDataSource(source);migration.setResourceLoader(new DefaultResourceLoader(authorityResources));migration.setChangeLog("classpath:db/changelog/db.changelog-master.yaml");migration.afterPropertiesSet(); var receiptMigration=new SpringLiquibase();receiptMigration.setDataSource(source);receiptMigration.setResourceLoader(new DefaultResourceLoader(authorityResources));receiptMigration.setChangeLog("classpath:db/changelog/415-pbac-atomic-authority-conversion.yaml");receiptMigration.afterPropertiesSet(); var firstMigration=new SpringLiquibase();firstMigration.setDataSource(source);firstMigration.setResourceLoader(new DefaultResourceLoader(authorityResources));firstMigration.setChangeLog("classpath:db/changelog/418-pbac-first-policy-publication.yaml");firstMigration.afterPropertiesSet();
        }

String carrierOutput=System.getenv("PBAC_OWNED_CARRIER_OUTPUT");if(carrierOutput!=null){var export=new ProcessBuilder("python3","scripts/platform/pbac/export_owned_carriers.py",carrierOutput);export.environment().put("DB_NAME",database);require(export.inheritIO().start().waitFor()==0,"restricted actual fullmaster carrier capture");}
var process=new ProcessBuilder("python3","scripts/platform/pbac/test_atomic_conversion_mysql.py");process.environment().put("DB_NAME",database);require(process.inheritIO().start().waitFor()==0,"actual atomic conversion SQL");var firstTests=new ProcessBuilder("python3","scripts/platform/pbac/test_first_policy_publication_mysql.py");firstTests.environment().put("DB_NAME",database);require(firstTests.inheritIO().start().waitFor()==0,"actual first policy publication SQL");var firstPdp=new ProcessBuilder("java","-cp",System.getProperty("java.class.path"),"FirstPolicyNativePdpOwned");firstPdp.environment().put("DB_NAME",database);require(firstPdp.inheritIO().start().waitFor()==0,"actual native source and first-policy dual PDP");
}finally{admin.execute("DROP DATABASE `"+database+"`");}}
}
