package com.tiny.platform.core.oauth.security;

import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.core.io.ClassPathResource;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.session.jdbc.JdbcIndexedSessionRepository;
import org.springframework.session.data.redis.RedisSessionRepository;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.StringRedisSerializer;
import org.springframework.data.redis.serializer.JdkSerializationRedisSerializer;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.mock.web.MockHttpSession;
import static org.junit.jupiter.api.Assertions.*;

/** Actual independent Spring Session repositories; own SQL database and Redis process only. */
class NativeOriginalSessionStoreIT {
 static final String ORIGINAL=SessionTokenSecurityState.class.getName()+".originalEvidence";
 @Test void jdbcTwoRepositoriesPreserveOriginalScopeDeadlineProofAndSanitizedPrincipal(){
  String password=System.getenv("DB_PASSWORD");if(password==null||password.isBlank())throw new IllegalStateException("DB_PASSWORD required");
  String base="jdbc:mysql://"+env("DB_HOST","127.0.0.1")+":"+env("DB_PORT","3306")+"/",options="?allowPublicKeyRetrieval=true&useSSL=false&serverTimezone=UTC";String username=env("DB_USER","root"),database="tp_pbac_"+UUID.randomUUID().toString().replace("-","");
  var admin=new JdbcTemplate(new DriverManagerDataSource(base+options,username,password));admin.execute("CREATE DATABASE `"+database+"`");
  try {
   var ds=new DriverManagerDataSource(base+database+options,username,password);
   new ResourceDatabasePopulator(new ClassPathResource("org/springframework/session/jdbc/schema-mysql.sql")).execute(ds);
   var jdbcA=new JdbcIndexedSessionRepository(new JdbcTemplate(ds),new TransactionTemplate(new DataSourceTransactionManager(ds)));
   var jdbcB=new JdbcIndexedSessionRepository(new JdbcTemplate(ds),new TransactionTemplate(new DataSourceTransactionManager(ds)));
   jdbcA.setDefaultMaxInactiveInterval(Duration.ofMinutes(30));jdbcB.setDefaultMaxInactiveInterval(Duration.ofMinutes(30));
   org.springframework.session.SessionRepository<org.springframework.session.Session> a=portable(jdbcA),b=portable(jdbcB);
   var original=original();var first=a.createSession();first.setAttribute(ORIGINAL,original);first.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,context(original));a.save(first);
   var restored=b.findById(first.getId());assertNotNull(restored);check(restored.getAttribute(ORIGINAL),restored.getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY));
   restored.setLastAccessedTime(Instant.now());b.save(restored);assertEquals(original,a.findById(first.getId()).getAttribute(ORIGINAL));
   b.deleteById(first.getId());assertNull(a.findById(first.getId()));
   assertEquals(0,new JdbcTemplate(ds).queryForObject("SELECT COUNT(*) FROM SPRING_SESSION_ATTRIBUTES",Integer.class));
  } finally { admin.execute("DROP DATABASE `"+database+"`"); }
 }
 @Test void redisTwoRepositoriesPreserveOriginalScopeDeadlineProofAndSanitizedPrincipal(){
  String port=System.getenv("PBAC_OWNED_REDIS_PORT");if(port==null)throw new IllegalStateException("owned Redis port required");
  var factory=new LettuceConnectionFactory("127.0.0.1",Integer.parseInt(port));factory.afterPropertiesSet();
  String namespace="tp_pbac_"+UUID.randomUUID().toString().replace("-","");
  try {
   var redisA=redis(factory,namespace);var redisB=redis(factory,namespace);org.springframework.session.SessionRepository<org.springframework.session.Session> a=portable(redisA),b=portable(redisB);var original=original();var first=a.createSession();first.setAttribute(ORIGINAL,original);first.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,context(original));a.save(first);
   var restored=b.findById(first.getId());assertNotNull(restored);check(restored.getAttribute(ORIGINAL),restored.getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY));
   restored.setLastAccessedTime(Instant.now());b.save(restored);assertEquals(original,a.findById(first.getId()).getAttribute(ORIGINAL));b.deleteById(first.getId());assertNull(a.findById(first.getId()));
   assertTrue(redisA.getSessionRedisOperations().keys(namespace+":*").isEmpty());
  } finally {factory.destroy();}
 }
 @SuppressWarnings({"rawtypes","unchecked"}) private static org.springframework.session.SessionRepository<org.springframework.session.Session> portable(org.springframework.session.SessionRepository repository){return repository;}
 private static RedisSessionRepository redis(LettuceConnectionFactory factory,String namespace){var template=new RedisTemplate<String,Object>();template.setConnectionFactory(factory);template.setKeySerializer(new StringRedisSerializer());template.setHashKeySerializer(new StringRedisSerializer());template.setValueSerializer(new JdkSerializationRedisSerializer());template.setHashValueSerializer(new JdkSerializationRedisSerializer());template.afterPropertiesSet();var repository=new RedisSessionRepository(template);repository.setRedisKeyNamespace(namespace);repository.setDefaultMaxInactiveInterval(Duration.ofMinutes(30));return repository;}
 private static VerifiedCredentialContext.Snapshot original(){Instant now=Instant.now();var origin=new CredentialRealmProof.VerificationOrigin("3",Instant.EPOCH,"TENANT",11L,11L,"8",Instant.EPOCH);var proof=new CredentialRealmProof(7L,21L,4L,new CredentialRealmProof.Realm(CredentialRealmProof.Kind.GLOBAL,null),"FACTOR_PASSWORD",now.minusSeconds(20),origin);return new VerifiedCredentialContext.Snapshot(7L,11L,"TENANT",11L,"a".repeat(64),Instant.EPOCH,now.plusSeconds(300),now.plusSeconds(300),List.of(proof),VerifiedCredentialContext.Kind.REQUEST);}
 private static SecurityContextImpl context(VerifiedCredentialContext.Snapshot original){var token=new MultiFactorAuthenticationToken("actor",null,MultiFactorAuthenticationToken.AuthenticationProviderType.LOCAL,Set.of(MultiFactorAuthenticationToken.AuthenticationFactorType.PASSWORD),AuthenticationFactorAuthorities.recordVerifiedFactors(List.of(),original.originalFactors()));token.setOriginalAuthentication(original);token.setDetails(new SecurityUser(7L,11L,"actor",null,List.of(),Set.of(),true,true,true,true,"version"));return new SecurityContextImpl(token);}
 private static void check(VerifiedCredentialContext.Snapshot original,SecurityContextImpl context){assertNotNull(original);var token=(MultiFactorAuthenticationToken)context.getAuthentication();assertEquals(original,token.getOriginalAuthentication());assertNull(((SecurityUser)token.getDetails()).getPassword());assertEquals(4L,original.originalFactors().getFirst().credentialGeneration());assertEquals("8",original.originalFactors().getFirst().verificationOrigin().scopeVersion());var session=new MockHttpSession();session.setAttribute(ORIGINAL,original);assertEquals(original,SessionTokenSecurityState.readOriginal(session,7L,"TENANT",11L,11L));assertNull(SessionTokenSecurityState.readOriginal(session,7L,"TENANT",12L,12L));assertNull(SessionTokenSecurityState.readOriginal(session,8L,"TENANT",11L,11L));assertEquals(original.authenticationUntil(),SessionTokenSecurityState.readOriginal(session,7L,"TENANT",11L,11L).authorityUntil());}
 private static String env(String key,String fallback){String value=System.getenv(key);return value==null||value.isBlank()?fallback:value;}
}
