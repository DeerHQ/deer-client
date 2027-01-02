package deer.client.driver.sqlserver;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class SqlServerMemoryDdlTest {
    @Test
    void laCodaVaSoloDopoLaDefinizione() {
        assertEquals("CREATE TABLE t (\n    a int\n)\nWITH (X);\nCREATE INDEX i (\n);\n",
                SqlServerMemoryDdl.close("CREATE TABLE t (\n    a int\n);\nCREATE INDEX i (\n);\n", "WITH (X)"));
    }
}
