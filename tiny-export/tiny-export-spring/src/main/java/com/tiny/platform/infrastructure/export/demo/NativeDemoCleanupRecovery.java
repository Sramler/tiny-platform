package com.tiny.platform.infrastructure.export.demo;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
/** Exact diagnostic recovery only. The caller must hold current registered technical-source PEP in this transaction. */
public final class NativeDemoCleanupRecovery {
    public record Command(UUID commandId,UUID generationId,long generationRevision,long cleanupRevision,UUID physicalOwner,long physicalEpoch){
        public Command{
            Objects.requireNonNull(commandId);
            Objects.requireNonNull(generationId);
            if(generationRevision<1||cleanupRevision<0||physicalEpoch<0||(physicalEpoch==0)!=(physicalOwner==null))throw new IllegalArgumentException("Exact cleanup recovery generation required");
        }
    }
    public record Receipt(UUID commandId,UUID generationId,long generationRevision,long beforeCleanupRevision,long afterCleanupRevision,String phase,UUID physicalOwner,long physicalEpoch,String inputHash){
    }
    static String phase(JdbcNativeDemoGenerationStore.State state,Command command,Instant now){
        if(!state.id().equals(command.generationId())||state.revision()!=command.generationRevision()||!Objects.equals(state.owner(),command.physicalOwner())||state.epoch()!=command.physicalEpoch())throw denied();
        return switch(state.status()){
            case "PENDING" -> {
                if(state.epoch()!=0||state.owner()!=null||state.staged()!=0||state.delegation()==null||state.authorityUntil()==null||now.isBefore(state.authorityUntil()))throw denied();
                yield "expire";
            }
            case "RUNNING" -> {
                if(state.epoch()<1||state.owner()==null||state.leaseUntil()==null||now.isBefore(state.leaseUntil()))throw denied();
                yield "fail";
            }
            case "FAILED","EXPIRED" -> {
                if(state.epoch()<1||state.owner()==null)throw denied();
                yield "cleanup";
            }
            default -> throw denied();
        }
        ;
    }
    static Receipt persistHeld(JdbcTemplate jdbc,JdbcNativeDemoGenerationStore.State state,Command command,Instant now,java.util.function.Consumer<Receipt> immutableReceipt){
        if(!TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Technical PEP owning transaction required");
        String phase=phase(state,command,now);
        long next=Math.addExact(command.cleanupRevision(),1);
        int changed=jdbc.update("UPDATE native_demo_usage_generation SET cleanup_state='READY',cleanup_revision=cleanup_revision+1,cleanup_reason=NULL,cleanup_next_at=NULL,cleanup_attempts=0 WHERE id=? AND revision=? AND cleanup_revision=? AND cleanup_state='BLOCKED' AND status=? AND lease_owner <=> ? AND lease_token=? AND delegation_id <=> ? AND input_hash=?",state.id().toString(),state.revision(),command.cleanupRevision(),state.status(),state.owner()==null?null:state.owner().toString(),state.epoch(),state.delegation()==null?null:state.delegation().toString(),state.inputHash());
        if(changed!=1)throw denied();
        var receipt=new Receipt(command.commandId(),state.id(),state.revision(),command.cleanupRevision(),next,phase,state.owner(),state.epoch(),state.inputHash());
        immutableReceipt.accept(receipt);
        return receipt;
    }
    private static AccessDeniedException denied(){
        return new AccessDeniedException("Exact blocked technical cleanup recovery required");
    }
}
