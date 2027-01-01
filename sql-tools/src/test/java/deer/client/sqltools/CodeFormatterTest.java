package deer.client.sqltools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.sql.SqlFlavor;
import java.util.List;
import org.junit.jupiter.api.Test;

class CodeFormatterTest {
    private static final List<String> STATEMENTS = List.of("null;", "v:=v+1;", "x := -1; -- nota\n",
            "select a,b into v,w from t where id=p and b='  x ; y';", "update t set a=1,b=\"Nome Col\" where id=2;",
            "if v>0 then v:=0; elsif v<-1 then raise no_data_found; else null; end if;",
            "for i in 1..10 loop dbms_output.put_line('i='||i); end loop;", "while v<10 loop v:=v+1; end loop;",
            "case v when 1 then null; else v:=case when w is null then 0 else 1 end; end case;",
            "insert into t(a,b) values(q'[it's]',:x);", "/* commento\n   su due righe */ commit;",
            "for r in (select * from t) loop exit when r.a%notfound; end loop;");
    private static final List<String> UNITS = List.of("begin %s end;", "declare v number:=0; begin %s end;",
            "create or replace procedure p(a in number,b out varchar2) is v t.a%%type; begin %s end p;",
            "create or replace function f(a number) return number is begin %s return a; end;",
            "create package body k as procedure p is begin %s end p; end k;",
            "create trigger g before insert on t for each row begin %s end;",
            "create type body o as member function f return number is begin %s return 1; end; end;",
            "declare cursor c is select a from t; begin %s exception when others then rollback; end;",
            "begin begin %s end; end;", "begin <<dentro>> begin %s end dentro; end;");

    private static final FormatOptions ALIGNED = new FormatOptions(2, FormatOptions.Case.UPPER,
            FormatOptions.Case.LOWER, 60, false, true, true, false, false, true, true);

    @Test
    void sullaRaccoltaISimboliRestanoELaSecondaVoltaNonCambiaNiente() {
        int sources = 0;
        for (FormatOptions o : List.of(FormatOptions.DEFAULT, ALIGNED)) {
            CodeFormatter formatter = new CodeFormatter(o);
            for (String unit : UNITS) {
                for (String statement : STATEMENTS) {
                    String sql = unit.formatted(statement) + "\n/\n";
                    CodeFormatter.Result r = formatter.format(sql, SqlFlavor.ORACLE);
                    assertEquals(List.of(), r.problems(), sql);
                    assertTrue(CodeFormatter.sameSymbols(sql, r.text(), SqlFlavor.ORACLE), r.text());
                    assertEquals(r.text(), formatter.format(r.text(), SqlFlavor.ORACLE).text(), sql);
                    sources++;
                }
            }
        }
        assertTrue(sources >= 100);
    }

    @Test
    void unBloccoSiRientra() {
        assertEquals("BEGIN\n    IF a = 1 THEN\n        NULL;\n    END IF;\nEND;\n/",
                new CodeFormatter(FormatOptions.DEFAULT).format("begin if a=1 then null; end if; end;\n/",
                        SqlFlavor.ORACLE).text().stripTrailing());
    }

    @Test
    void ilCodiceIncompletoRestaComEConLaRiga() {
        var r = new CodeFormatter(FormatOptions.DEFAULT).format("select 1,\n'aperto from t", SqlFlavor.ORACLE);
        assertEquals("select 1,\n'aperto from t", r.text());
        assertEquals(List.of(new CodeFormatter.Problem(2, CodeFormatter.Reason.INCOMPLETE)), r.problems());
        String block = "begin\nif a then null;\nend;";
        assertEquals(block, new CodeFormatter(FormatOptions.DEFAULT).format(block, SqlFlavor.ORACLE).text());
    }

    @Test
    void zoneEscluseSoleMaiuscoleEProfilo() throws Exception {
        String excluded = "select a,b from t;\n-- @formatter:off\nselect  1   from dual;\n-- @formatter:on\n";
        assertTrue(new CodeFormatter(FormatOptions.DEFAULT).format(excluded, SqlFlavor.ORACLE).text()
                .contains("-- @formatter:off\nselect  1   from dual;\n-- @formatter:on"));
        FormatOptions caseOnly = new FormatOptions(4, FormatOptions.Case.UPPER, FormatOptions.Case.KEEP, 120, false,
                false, true, false, true, false, false);
        assertEquals("SELECT  a\n   FROM t",
                new CodeFormatter(caseOnly).format("select  a\n   from t", SqlFlavor.STANDARD).text());
        for (FormatOptions o : List.of(FormatOptions.DEFAULT, ALIGNED, caseOnly)) {
            assertEquals(o, FormatProfile.read(FormatProfile.write(o)));
        }
    }

    @Test
    void diecimilaRigheSiFormattanoESiMisurano() {
        String sql = "begin\n" + "v := v + 1;\nif v > 0 then\nupdate t set a = v where id = 1;\nend if;\n"
                .repeat(2500) + "end;\n/\n";
        long start = System.nanoTime();
        var r = new CodeFormatter(FormatOptions.DEFAULT).format(sql, SqlFlavor.ORACLE);
        System.out.println("Formattazione di " + sql.lines().count() + " righe: "
                + (System.nanoTime() - start) / 1_000_000 + " ms");
        assertEquals(List.of(), r.problems());
    }
}
