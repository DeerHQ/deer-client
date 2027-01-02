package deer.client.driver.sqlserver;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class SqlServerPolicyExpressionTest {
    private static final String EQ = "<Operator><TypeClass>Bool</TypeClass><OpType>EQ</OpType><Count>2</Count>"
            + "<Attribute><TypeClass>Bool</TypeClass><Name>AutoShrink</Name></Attribute><Function><TypeClass>Bool"
            + "</TypeClass><FunctionType>False</FunctionType><ReturnType>Bool</ReturnType><Count>0</Count>"
            + "</Function></Operator>";

    @Test
    void unaProprietaIgnotaNonValeComeRispettata() {
        var term = SqlServerPolicyExpression.parse(EQ).orElseThrow();
        assertEquals(Optional.of(true), SqlServerPolicyExpression.evaluate(term, Map.of("AutoShrink", "false")));
        assertEquals(Optional.of(false), SqlServerPolicyExpression.evaluate(term, Map.of("AutoShrink", "true")));
        assertEquals(Optional.empty(), SqlServerPolicyExpression.evaluate(term, Map.of()));
        assertEquals(Optional.empty(),
                SqlServerPolicyExpression.parse(EQ.replace("False", "ExecuteSql")));
    }
}
