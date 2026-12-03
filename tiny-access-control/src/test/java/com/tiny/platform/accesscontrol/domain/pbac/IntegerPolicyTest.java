package com.tiny.platform.accesscontrol.domain.pbac;
import static org.junit.jupiter.api.Assertions.*;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import java.util.*;
import org.junit.jupiter.api.Test;
class IntegerPolicyTest {
    private final Attribute amount=new Attribute(Namespace.RESOURCE,"amount"),limit=new Attribute(Namespace.SUBJECT,"limit");
    @Test void canonicalLongValuesNeverRoundOrCoerce() {
        for(long number:List.of(Long.MIN_VALUE,-1L,0L,1L,9007199254740993L,Long.MAX_VALUE))assertEquals(number,new IntegerValue(Long.toString(number)).number());
        for(String invalid:List.of("00","-0","+1","1.0","1e2"," 1","1\n","１２","9223372036854775808","-9223372036854775809"))assertThrows(IllegalArgumentException.class,()->new IntegerValue(invalid));
    }
    @Test void orderingPreservesUnknownAndDoesNotOverflowAtLongExtremes() {
        assertEquals(Match.TRUE,new Compare(amount,Comparison.LT,new IntegerValue(Long.MAX_VALUE)).evaluate(Map.of(amount,new IntegerValue(Long.MIN_VALUE))));
        assertEquals(Match.TRUE,new CompareAttributes(amount,Comparison.GT,limit).evaluate(Map.of(amount,new IntegerValue(Long.MAX_VALUE),limit,new IntegerValue(Long.MIN_VALUE))));
        for(var comparison:Comparison.values()) {
            var condition=new Compare(amount,comparison,new IntegerValue(1));
            assertEquals(Match.UNKNOWN,condition.evaluate(Map.of()));assertEquals(Match.UNKNOWN,condition.evaluate(Map.of(amount,new Text("1"))));
            assertEquals(Match.UNKNOWN,new Not(condition).evaluate(Map.of()));
            assertEquals(Match.UNKNOWN,new CompareAttributes(amount,comparison,limit).evaluate(Map.of(amount,new IntegerValue(1))));
        }
    }
    @Test void publicationAndTrustedFactsRequireTheRegisteredIntegerType() {
        var schema=new AttributeSchema(Map.of(amount,AttributeSchema.Type.INTEGER,limit,AttributeSchema.Type.INTEGER));
        assertDoesNotThrow(()->schema.validate(new CompareAttributes(amount,Comparison.LTE,limit)));
        assertDoesNotThrow(()->schema.validate(new Equal(amount,new IntegerValue(2))));
        assertThrows(IllegalArgumentException.class,()->schema.validateFacts(Map.of(amount,new Text("2"))));
        assertThrows(IllegalArgumentException.class,()->schema.validate(new Equal(amount,new Text("2"))));
        var text=new AttributeSchema(Map.of(amount,AttributeSchema.Type.TEXT,limit,AttributeSchema.Type.INTEGER));
        assertThrows(IllegalArgumentException.class,()->text.validate(new Compare(amount,Comparison.GT,new IntegerValue(1))));
        assertThrows(IllegalArgumentException.class,()->text.validate(new CompareAttributes(amount,Comparison.GT,limit)));
    }
}
