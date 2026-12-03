package com.tiny.platform.infrastructure.menu.pbac;
import com.tiny.platform.accesscontrol.adapter.web.dto.MenuCommands;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class MenuPresentationTest {
 private MenuCommands.Definition definition(int type,Long parent,String presentation){return new MenuCommands.Definition("test-page","测试页面","/test","",true,0,"","",false,false,type,parent,true,presentation);}
 @Test void rejectsInvalidKindsAndOwnerlessTabs(){assertThrows(IllegalArgumentException.class,()->definition(0,1L,"TAB"));assertThrows(IllegalArgumentException.class,()->definition(1,null,"TAB"));assertThrows(IllegalArgumentException.class,()->definition(1,1L,"other"));}
 @Test void requiresEnabledStandalonePageAndProtectsChildren(){
  Map<Long,Map<String,Object>> rows=new HashMap<>();rows.put(1L,Map.of("type",0,"enabled",true,"presentation","PAGE"));
  assertThrows(IllegalArgumentException.class,()->PbacMenuAdministration.validatePresentation(rows,null,definition(1,1L,"TAB")));
  rows.put(1L,Map.of("type",1,"enabled",true,"presentation","PAGE"));
  assertDoesNotThrow(()->PbacMenuAdministration.validatePresentation(rows,null,definition(1,1L,"TAB")));
  rows.put(2L,Map.of("type",1,"enabled",true,"presentation","TAB","parentId","1"));
  assertThrows(IllegalArgumentException.class,()->PbacMenuAdministration.validatePresentation(rows,1L,definition(0,null,"PAGE")));
  assertThrows(IllegalArgumentException.class,()->PbacMenuAdministration.validatePresentation(rows,null,definition(1,2L,"TAB")));
 }
}
