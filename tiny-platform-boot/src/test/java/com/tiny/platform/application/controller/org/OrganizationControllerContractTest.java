package com.tiny.platform.application.controller.org;
import com.tiny.platform.workforce.application.pbac.OrganizationCommands;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
/** Transport contract only. Actual admission, source/current/proposed policies and commit are separate MySQL gates. */
class OrganizationControllerContractTest {
    private static Map<String,Object> body(Object parent){var definition=new LinkedHashMap<String,Object>();definition.put("unitType","DEPT");definition.put("code","CHILD");definition.put("name","Child");definition.put("parentId",parent);definition.put("sortOrder",0);definition.put("status","ACTIVE");return Map.of("commandId",UUID.randomUUID().toString(),"expectedRevision","ABSENT","definition",definition);}
    @Test void preservesFullDefinitionAndStringParentBeyondJavascriptPrecision(){var commands=mock(OrganizationCommands.class);var controller=new OrganizationController(commands);controller.create(body("9007199254740993"));var capture=ArgumentCaptor.forClass(OrganizationCommands.Command.class);verify(commands).create(capture.capture());assertEquals("9007199254740993",capture.getValue().definition().parentId());assertEquals("ABSENT",capture.getValue().expectedRevision());}
    @Test void rejectsNumericMalformedOverflowOrUnknownFieldsBeforeCallingCommands(){var commands=mock(OrganizationCommands.class);var controller=new OrganizationController(commands);for(Object parent:List.of(1,"0","01","-1","9223372036854775808","1.0"))assertThrows(IllegalArgumentException.class,()->controller.create(body(parent)));var injected=new HashMap<>(body(null));injected.put("tenantId","21");assertThrows(IllegalArgumentException.class,()->controller.create(injected));assertThrows(IllegalArgumentException.class,()->controller.create(Map.of("name","partial")));verifyNoInteractions(commands);}
}
