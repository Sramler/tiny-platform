package com.tiny.platform.infrastructure.menu.pbac;
import com.tiny.platform.accesscontrol.adapter.web.dto.MenuView;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class RouteTabNavigationTest {
 private MenuView page(long id,Long parent,boolean hidden,String presentation){return new MenuView(id,null,"PLATFORM","page-"+id,"页面","/page-"+id,"",true,0,"","",hidden,false,1,parent,true,1L,true,List.of(),MenuView.ProjectionKind.MENU,presentation);}
 @Test void childNeedsIndependentlyAuthorizedParent(){
  var parent=page(1,null,false,"PAGE");var child=page(2,1L,true,"TAB");
  assertTrue(StructuralMenuAncestors.close(null,List.of(child),List.of(),row->true).rows().isEmpty());
  var rows=StructuralMenuAncestors.close(null,List.of(child,parent),List.of(),row->true).rows();
  assertEquals(Set.of(1L,2L),rows.keySet());assertTrue(rows.get(2L).hidden());assertEquals(MenuView.ProjectionKind.MENU,rows.get(1L).projectionKind());
 }
}
