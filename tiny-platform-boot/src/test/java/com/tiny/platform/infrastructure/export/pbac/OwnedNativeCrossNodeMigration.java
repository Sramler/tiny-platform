package com.tiny.platform.infrastructure.export.pbac;
/** Maintenance-only initializer. Runtime handoff pods never receive its maintenance credential. */
public final class OwnedNativeCrossNodeMigration extends OwnedNativeExport407Fixture {
 public static void main(String[] args)throws Exception {
  if(args.length!=1||!args[0].matches("tp_pbac_[a-f0-9]{16}_[a-f0-9]{32}"))throw new IllegalArgumentException("Exact isolated cluster-owned schema required");
  String password=System.getenv("DB_PASSWORD");if(password==null||password.isBlank()||!"root".equals(System.getenv("DB_USER")))throw new IllegalStateException("Explicit maintenance credential required");
  var probe=new OwnedNativeCrossNodeMigration();probe.database=args[0];
  probe.source=new org.springframework.jdbc.datasource.DriverManagerDataSource("jdbc:mysql://mysql:3306/"+args[0]+"?allowPublicKeyRetrieval=true&useSSL=false&serverTimezone=UTC",System.getenv("DB_USER"),password);
  probe.jdbc=new org.springframework.jdbc.core.JdbcTemplate(probe.source);
  if(!args[0].equals(probe.jdbc.queryForObject("SELECT DATABASE()",String.class)))throw new IllegalStateException("Owned schema binding changed");
  probe.installMaster();System.out.println("PASS maintenance actual fullmaster exact owned schema");
 }
}
