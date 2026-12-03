package com.tiny.platform.infrastructure.export.demo;

import com.tiny.platform.infrastructure.export.core.*;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.access.AccessDeniedException;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Public command dispatch must reject before reading a held preparation or performing any mutation. */
class NativeDemoEntryDispatchTest {
    private static <T> T mocked(Class<T> type){return mock(type,withSettings().mockMaker(org.mockito.MockMakers.INLINE));}
    private static <T> T untouched(Class<T> type){return mock(type,withSettings().mockMaker(org.mockito.MockMakers.INLINE).defaultAnswer(call->{throw new AssertionError("Rejected dispatch invoked "+call.getMethod().getName());}));}
    private final NativeDemoUsageAuthority authority=mocked(NativeDemoUsageAuthority.class);
    private final JdbcNativeDemoUsageRows rows=untouched(JdbcNativeDemoUsageRows.class);
    private final JdbcNativeDemoPreparedCommands preparations=mocked(JdbcNativeDemoPreparedCommands.class);
    private final JdbcNativeDemoConfirmation.Generation generation=untouched(JdbcNativeDemoConfirmation.Generation.class);
    private final JdbcNativeDemoConfirmation confirmation=new JdbcNativeDemoConfirmation(authority,rows,preparations,generation);
    @ParameterizedTest @ValueSource(strings={"create","update","delete","clear","generate"})
    void prepareAndCommitRequireTheirEntireCurrentActionSet(String verb){
        Set<String> checks=switch(verb){case "clear"->Set.of("clear","delete");case "generate"->Set.of("generate","create");default->Set.of(verb);};
        when(authority.execute(anySet(),any())).thenThrow(new AccessDeniedException("Current source rejected"));
        var intent=new NativeDemoUsageConfirmation.Intent(UUID.randomUUID(),verb,Map.of(),new NativeDemoUsageConfirmation.Expected("7","PLATFORM",null));
        assertThrows(AccessDeniedException.class,()->confirmation.prepare(intent));
        var commit=new NativeDemoUsageConfirmation.Commit(UUID.randomUUID(),UUID.randomUUID());when(preparations.verbHint(commit)).thenReturn(verb);
        assertThrows(AccessDeniedException.class,()->confirmation.commit(verb,commit));
        verify(authority,times(2)).execute(eq(checks),any());verify(preparations).verbHint(commit);
        verifyNoMoreInteractions(preparations);
    }
    @Test void routeCannotBorrowAnotherPreparedVerb(){
        var command=new NativeDemoUsageConfirmation.Commit(UUID.randomUUID(),UUID.randomUUID());when(preparations.verbHint(command)).thenReturn("delete");
        assertThrows(AccessDeniedException.class,()->confirmation.commit("update",command));verify(authority,never()).execute(anySet(),any());
    }
    @ParameterizedTest @ValueSource(booleans={false,true})
    void listRequiresSelectedViewOrEditActionAlongsideList(boolean editing){
        var source=untouched(DataSource.class);var actual=new JdbcNativeDemoUsageRows(source,new ObjectMapper(),authority,ignored->{});
        when(authority.execute(anySet(),any())).thenThrow(new AccessDeniedException("Selected branch rejected"));
        assertThrows(AccessDeniedException.class,()->{if(editing)actual.listForEdit(Map.of(),0,20);else actual.list(Map.of(),0,20);});
        verify(authority).execute(eq(Set.of("list",editing?"update":"read")),any());
    }
}
