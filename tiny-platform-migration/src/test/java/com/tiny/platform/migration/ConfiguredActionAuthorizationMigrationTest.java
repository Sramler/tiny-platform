package com.tiny.platform.migration;
import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import org.junit.jupiter.api.Test;
class ConfiguredActionAuthorizationMigrationTest {
    private static Map<String,Object> row(int group,String action,boolean negated){return Map.of("requirement_group",group,"permission_code",action,"negated",negated);}
    @Test void retiresOnlyExactPositiveConjunction(){
        assertTrue(ConfiguredActionAuthorizationMigration.isReadEditConjunction(List.of(row(0,"read",false),row(0,"edit",false)),"read","edit"));
        assertFalse(ConfiguredActionAuthorizationMigration.isReadEditConjunction(List.of(row(0,"read",false),row(1,"edit",false)),"read","edit"));
        assertFalse(ConfiguredActionAuthorizationMigration.isReadEditConjunction(List.of(row(0,"read",true),row(0,"edit",false)),"read","edit"));
        assertFalse(ConfiguredActionAuthorizationMigration.isReadEditConjunction(List.of(row(0,"read",false),row(0,"edit",false),row(0,"approval",false)),"read","edit"));
    }
    @Test void uriShapePreservesLiteralBoundaries(){
        assertEquals("/orders/{}/edit",ConfiguredActionAuthorizationMigration.shape("/orders/{orderId}/edit"));
        assertNotEquals(ConfiguredActionAuthorizationMigration.shape("/orders/{id}"),ConfiguredActionAuthorizationMigration.shape("/orders/{id}/edit"));
    }
}
