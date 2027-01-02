package deer.client.sqltools;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.sql.SqlFlavor;
import java.util.List;
import org.junit.jupiter.api.Test;

class TsqlBlockFormatterTest {
    @Test
    void procedureEBlocchiTsqlSiRientranoESonoStabili() {
        String sql = "create procedure p @a int, @b int as begin set nocount on if @a > 0 begin select a from t end "
                + "else print 'no' begin try delete from t where id = @b end try begin catch throw; end catch end\nGO\n";
        CodeFormatter formatter = new CodeFormatter(FormatOptions.DEFAULT);
        var once = formatter.format(sql, SqlFlavor.SQLSERVER);
        assertEquals(List.of(), once.problems());
        assertEquals(once.text(), formatter.format(once.text(), SqlFlavor.SQLSERVER).text());
    }
}
