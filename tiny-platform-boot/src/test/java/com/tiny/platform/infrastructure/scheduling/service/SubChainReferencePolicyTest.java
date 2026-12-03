package com.tiny.platform.infrastructure.scheduling.service;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static com.tiny.platform.infrastructure.scheduling.service.SubChainReferencePolicy.*;

class SubChainReferencePolicyTest {
    @Test void pinsPublishedChildVersionAndAllowsSiblingReuse() {
        var versions=Map.of(1L,new Version(null,10,1,true,List.of(2L,2L)),2L,new Version(null,20,2,true,List.of()));
        assertThat(validate(1,versions,8)).containsExactly(1L,2L);
    }
    @Test void rejectsCrossTenantAndPlatformTenantReferences() {
        for (Long tenant : List.of(1L,2L)) {
            var versions=Map.of(1L,new Version(null,10,1,true,List.of(2L)),2L,new Version(tenant,20,2,true,List.of()));
            assertThatThrownBy(()->validate(1,versions,8)).isInstanceOf(IllegalArgumentException.class);
        }
    }
    @Test void rejectsIndirectRecursionEvenThroughAnotherVersionOfTheSameChain() {
        var versions=Map.of(1L,new Version(null,10,1,true,List.of(2L)),2L,new Version(null,20,2,true,List.of(3L)),
                3L,new Version(null,10,3,true,List.of()));
        assertThatThrownBy(()->validate(1,versions,8)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void rejectsUnpublishedMissingAndTooDeepReferences() {
        assertThatThrownBy(()->validate(1,Map.of(1L,new Version(null,10,1,true,List.of(2L))),8)).isInstanceOf(IllegalArgumentException.class);
        var versions=Map.of(1L,new Version(null,10,1,true,List.of(2L)),2L,new Version(null,20,2,false,List.of()));
        assertThatThrownBy(()->validate(1,versions,8)).isInstanceOf(IllegalArgumentException.class);
        var published=Map.of(1L,new Version(null,10,1,true,List.of(2L)),2L,new Version(null,20,2,true,List.of()));
        assertThatThrownBy(()->validate(1,published,1)).isInstanceOf(IllegalArgumentException.class);
    }
}
