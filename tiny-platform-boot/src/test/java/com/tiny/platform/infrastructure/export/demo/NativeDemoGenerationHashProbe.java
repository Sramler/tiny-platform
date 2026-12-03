package com.tiny.platform.infrastructure.export.demo;
import java.util.*;import java.time.LocalDate;
import com.tiny.platform.infrastructure.export.core.NativeDemoUsageCommands;
import static org.junit.jupiter.api.Assertions.*;
/** Deterministic output across separately salted Map.of JVMs; altered fixed input remains rejected. */
public final class NativeDemoGenerationHashProbe {
 public static void main(String[] args){var mapper=new tools.jackson.databind.ObjectMapper();var uuid=UUID.fromString("5eac976b-f9eb-4a9d-b947-9315d57ce6f8");var command=new NativeDemoUsageCommands.Generate(uuid,LocalDate.of(2026,10,9),1,2,"OWNED");var plan=new NativeDemoGenerationPlan(command,1000,mapper);assertNotEquals(plan.inputHash(),new NativeDemoGenerationPlan(new NativeDemoUsageCommands.Generate(uuid,command.firstDate(),1,2,"CHANGED"),1000,mapper).inputHash());assertNotEquals(plan.inputHash(),new NativeDemoGenerationPlan(command,1001,mapper).inputHash());assertNotEquals(plan.rowHash(0),plan.rowHash(1));assertThrows(IllegalArgumentException.class,()->plan.batchCommand(1));System.out.println(plan.inputHash()+":"+plan.rowHash(0)+":"+plan.rowHash(1)+":"+NativeDemoGenerationPlan.definitionHash());}
}
