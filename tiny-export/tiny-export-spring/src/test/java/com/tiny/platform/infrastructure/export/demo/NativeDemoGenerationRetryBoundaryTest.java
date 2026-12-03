package com.tiny.platform.infrastructure.export.demo;
import java.util.*;import java.time.*;
import com.tiny.platform.infrastructure.export.core.NativeDemoGenerationRetry;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import static org.junit.jupiter.api.Assertions.*;
class NativeDemoGenerationRetryBoundaryTest {
 final Instant now=Instant.parse("2026-11-17T00:00:00Z");
 JdbcNativeDemoGenerationStore.State state(long actor,String scope,Long scopeId,String status,UUID owner,long epoch,UUID delegation,Instant until){return new JdbcNativeDemoGenerationStore.State(UUID.randomUUID(),UUID.randomUUID(),actor,scope,scopeId,"a".repeat(64),"b".repeat(64),null,0,status,7,delegation,until,owner,epoch,null);}
 @Test void onlySameOwnerAndScopeUnclaimedLivePendingMayRetry(){
  UUID delegation=UUID.randomUUID();
  assertDoesNotThrow(()->JdbcNativeDemoGenerationRetry.requireOwner(state(1481,"PLATFORM",null,"PENDING",null,0,delegation,now.plusSeconds(1)),1481,"PLATFORM",null,now));
  for(var bad:List.of(state(3289,"PLATFORM",null,"PENDING",null,0,delegation,now.plusSeconds(1)),state(1481,"TENANT",1L,"PENDING",null,0,delegation,now.plusSeconds(1)),state(1481,"PLATFORM",null,"FAILED",null,0,delegation,now.plusSeconds(1)),state(1481,"PLATFORM",null,"PENDING",UUID.randomUUID(),1,delegation,now.plusSeconds(1)),state(1481,"PLATFORM",null,"PENDING",null,0,null,now.plusSeconds(1)),state(1481,"PLATFORM",null,"PENDING",null,0,delegation,now)))assertThrows(AccessDeniedException.class,()->JdbcNativeDemoGenerationRetry.requireOwner(bad,1481,"PLATFORM",null,now));
 }
 @Test void revisionContractRejectsAmbiguityAndNeverAcceptsDeadlines(){
  UUID id=UUID.randomUUID();assertDoesNotThrow(()->new NativeDemoGenerationRetry.Command(id,"1","0"));
  for(String value:List.of("-1","01","","1.0","9223372036854775808"))assertThrows(IllegalArgumentException.class,()->new NativeDemoGenerationRetry.Command(id,"1",value));
  assertThrows(IllegalArgumentException.class,()->new NativeDemoGenerationRetry.Command(id,"0","0"));
 }
}
