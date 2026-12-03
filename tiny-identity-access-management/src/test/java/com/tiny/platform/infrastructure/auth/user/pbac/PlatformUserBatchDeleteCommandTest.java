package com.tiny.platform.infrastructure.auth.user.pbac;

import com.tiny.platform.infrastructure.auth.user.dto.PlatformUserManagementDtos.PlatformUserBatchDeleteCommand;
import com.tiny.platform.infrastructure.auth.user.dto.PlatformUserManagementDtos.PlatformUserDeleteTarget;
import com.tiny.platform.infrastructure.core.exception.exception.BusinessException;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PlatformUserBatchDeleteCommandTest {
    private static PlatformUserBatchDeleteCommand command(List<PlatformUserDeleteTarget> targets) {
        return new PlatformUserBatchDeleteCommand(UUID.randomUUID(),targets);
    }
    @Test void locksUseStableSortedIdsWithoutChangingExpectedRevisions() {
        var result=JdbcPlatformUserMutations.validateDeleteCommand(command(List.of(new PlatformUserDeleteTarget(9L,"3"),new PlatformUserDeleteTarget(2L,"1"))));
        assertEquals(List.of(new PlatformUserDeleteTarget(2L,"1"),new PlatformUserDeleteTarget(9L,"3")),result);
        assertThrows(UnsupportedOperationException.class,()->result.clear());
    }
    @Test void duplicateTargetsCannotSmuggleDifferentRevisions() {
        assertThrows(BusinessException.class,()->JdbcPlatformUserMutations.validateDeleteCommand(command(List.of(new PlatformUserDeleteTarget(2L,"1"),new PlatformUserDeleteTarget(2L,"2")))));
    }
    @Test void commandIsBoundedAndRequiresIdentity() {
        assertThrows(BusinessException.class,()->JdbcPlatformUserMutations.validateDeleteCommand(null));
        assertThrows(BusinessException.class,()->JdbcPlatformUserMutations.validateDeleteCommand(new PlatformUserBatchDeleteCommand(null,List.of(new PlatformUserDeleteTarget(2L,"1")))));
        assertThrows(BusinessException.class,()->JdbcPlatformUserMutations.validateDeleteCommand(command(List.of())));
        assertThrows(BusinessException.class,()->JdbcPlatformUserMutations.validateDeleteCommand(command(java.util.stream.LongStream.rangeClosed(1,101).mapToObj(id->new PlatformUserDeleteTarget(id,"1")).toList())));
    }
    @Test void revisionRejectsAmbiguousOrOverflowingValues() {
        for(String revision:Arrays.asList(null,"0","-1","01"," 1","1.0","9223372036854775807","9999999999999999999"))
            assertThrows(BusinessException.class,()->JdbcPlatformUserMutations.validateDeleteCommand(command(List.of(new PlatformUserDeleteTarget(2L,revision)))));
        assertThrows(BusinessException.class,()->JdbcPlatformUserMutations.validateDeleteCommand(command(List.of(new PlatformUserDeleteTarget(0L,"1")))));
    }
}
