package com.tiny.platform.accesscontrol.infrastructure.jpa.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PolicyConfigurationCodecTest {
    private final PolicyReleaseCodec codec=new PolicyReleaseCodec();
    @Test void oldReleaseKeepsVersionOneBytesAndDoesNotInventConfiguration(){
        String original="{\"schemaVersion\":1,\"release\":{\"epoch\":7,\"policies\":[],\"platformConstraints\":[]}}";
        var release=codec.decode(original.getBytes(StandardCharsets.UTF_8));assertNull(release.configurationChanges());
        assertEquals(original,new String(codec.encode(release),StandardCharsets.UTF_8));
    }
    @Test void configurationChangesRoundTripOnlyInVersionTwo(){
        var change=new ConfigurationChanges.BaselineChange("SELF_SERVICE","PLATFORM",3,"a".repeat(64),false,List.of());
        var release=new PolicyRelease(8,List.of(),List.of(),new ConfigurationChanges(List.of(),List.of(change)));
        String encoded=new String(codec.encode(release),StandardCharsets.UTF_8);assertTrue(encoded.startsWith("{\"schemaVersion\":2,"));assertEquals(release,codec.decode(codec.encode(release)));
        assertThrows(IllegalArgumentException.class,()->codec.decode(encoded.replace("\"schemaVersion\":2","\"schemaVersion\":1").getBytes(StandardCharsets.UTF_8)));
        assertThrows(IllegalArgumentException.class,()->codec.decode(encoded.replace("\"baseRevision\":3","\"baseRevision\":\"3\"").getBytes(StandardCharsets.UTF_8)));
        assertThrows(IllegalArgumentException.class,()->codec.decode(encoded.replace("\"enabled\":false","\"enabled\":\"false\"").getBytes(StandardCharsets.UTF_8)));
    }
    @Test void missingConfigurationInVersionTwoIsRejected(){
        String missing="{\"schemaVersion\":2,\"release\":{\"epoch\":8,\"policies\":[],\"platformConstraints\":[]}}";
        assertThrows(IllegalArgumentException.class,()->codec.decode(missing.getBytes(StandardCharsets.UTF_8)));
    }
    @Test void optionalFieldCapabilitiesPreserveHistoricalDefinitionsAndRequiredValidation(){
        var definition=new ConfigurationChanges.Definition("test:object:edit","object",List.of(),false,
            new FieldAccess.Capabilities(Set.of("name"),Set.of("name")));
        var change=new ConfigurationChanges.OperationChange(1,"b".repeat(64),List.of(definition),List.of(new ConfigurationChanges.Binding("test.edit","test:object:edit")));
        var release=new PolicyRelease(8,List.of(),List.of(),new ConfigurationChanges(List.of(change),List.of()));
        String json=new String(codec.encode(release),StandardCharsets.UTF_8);
        assertEquals(release,codec.decode(json.getBytes(StandardCharsets.UTF_8)));
        String old=json.replace(",\"fieldCapabilities\":{\"readable\":[\"name\"],\"writable\":[\"name\"]}","");
        assertNotEquals(json,old);
        assertNull(codec.decode(old.getBytes(StandardCharsets.UTF_8)).configurationChanges().operations().getFirst().definitions().getFirst().fieldCapabilities());
        assertThrows(RuntimeException.class,()->codec.decode(old.replace(",\"tenantTemplateAllowed\":false","").getBytes(StandardCharsets.UTF_8)));
        assertThrows(RuntimeException.class,()->codec.decode(json.replace("\"readable\":[\"name\"]","\"readable\":null").getBytes(StandardCharsets.UTF_8)));
    }
}
