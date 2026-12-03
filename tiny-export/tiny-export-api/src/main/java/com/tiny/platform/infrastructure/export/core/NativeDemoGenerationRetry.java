package com.tiny.platform.infrastructure.export.core;
import java.util.*;
/** Explicit control of the original job; never creates or renews a delegation. */
public interface NativeDemoGenerationRetry {
 record Command(UUID commandId,String expectedGenerationRevision,String expectedDispatchRevision){
  public Command{Objects.requireNonNull(commandId);number(expectedGenerationRevision,false);number(expectedDispatchRevision,true);}
  private static void number(String value,boolean zero){if(value==null||!value.matches(zero?"0|[1-9][0-9]*":"[1-9][0-9]*"))throw new IllegalArgumentException("Canonical revision required");Long.parseLong(value);}
 }
 record Receipt(UUID commandId,UUID jobId,String generationRevision,String dispatchRevision,String dispatchState){}
 final class Conflict extends RuntimeException {public Conflict(){super("Retry command already recorded; refresh current state");}}
 Receipt retry(UUID jobId,Command command);
}
