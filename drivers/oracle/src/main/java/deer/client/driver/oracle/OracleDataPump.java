package deer.client.driver.oracle;

import deer.client.db.admin.AdminStatement;
import deer.client.db.backup.DataPump;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Data Pump attraverso {@code DBMS_DATAPUMP}, e gli script di RMAN. I lavori
 * sono processi del server: chiudere il client non li interrompe. Nessuna
 * password compare: si lavora sulla sessione già aperta.
 */
final class OracleDataPump implements DataPump {
    private static String literal(String value) {
        return "'" + value.replace("'", "''") + "'";
    }

    /** Come li scrive il catalogo: maiuscoli, a meno che l'utente non li metta fra virgolette. */
    static String name(String typed) {
        String s = typed.strip();
        return s.length() > 1 && s.startsWith("\"") && s.endsWith("\"")
                ? s.substring(1, s.length() - 1) : s.toUpperCase(Locale.ROOT);
    }

    private static String in(List<String> names) {
        return "IN (" + names.stream().map(n -> literal(name(n))).collect(Collectors.joining(",")) + ")";
    }

    private static void require(boolean ok) {
        if (!ok) {
            throw new IllegalArgumentException("Data Pump: manca un valore");
        }
    }

    private static String file(String file, String directory, String type) {
        return "  DBMS_DATAPUMP.ADD_FILE(h, " + literal(file) + ", " + literal(directory)
                + (type == null ? "" : ", filetype => DBMS_DATAPUMP." + type) + ");\n";
    }

    private static String logName(String file) {
        int dot = file.lastIndexOf('.');
        return (dot > 0 ? file.substring(0, dot) : file) + ".log";
    }

    private static String filters(Scope scope, String schema, List<String> names) {
        if (scope == Scope.FULL) {
            return "";
        }
        require(!names.isEmpty());
        if (scope == Scope.SCHEMAS) {
            return "  DBMS_DATAPUMP.METADATA_FILTER(h, 'SCHEMA_EXPR', " + literal(in(names)) + ");\n";
        }
        require(!schema.isBlank());
        return "  DBMS_DATAPUMP.METADATA_FILTER(h, 'SCHEMA_EXPR', " + literal(in(List.of(schema))) + ");\n"
                + "  DBMS_DATAPUMP.METADATA_FILTER(h, 'NAME_EXPR', " + literal(in(names)) + ");\n";
    }

    private static String mode(Scope scope) {
        return switch (scope) {
            case SCHEMAS -> "SCHEMA";
            case TABLES -> "TABLE";
            case FULL -> "FULL";
        };
    }

    private static String content(Content content) {
        return switch (content) {
            case ALL -> "";
            case METADATA -> "  DBMS_DATAPUMP.DATA_FILTER(h, 'INCLUDE_ROWS', 0);\n";
            case DATA -> "  DBMS_DATAPUMP.SET_PARAMETER(h, 'INCLUDE_METADATA', 0);\n";
        };
    }

    /**
     * Il blocco che apre il lavoro, lo avvia e lo aspetta. Un errore nella preparazione cancella il lavoro;
     * un lavoro che non si completa è un errore, mai una copia data per riuscita.
     */
    private static AdminStatement block(String operation, String mode, String job, String setup) {
        require(!job.isBlank());
        return AdminStatement.of("DECLARE\n  h NUMBER;\n  stato VARCHAR2(30);\n  avviato BOOLEAN := FALSE;\nBEGIN\n"
                + "  h := DBMS_DATAPUMP.OPEN(" + literal(operation) + ", " + literal(mode) + ", job_name => "
                + literal(name(job)) + ");\n" + setup
                + "  DBMS_DATAPUMP.START_JOB(h);\n  avviato := TRUE;\n"
                + "  DBMS_DATAPUMP.WAIT_FOR_JOB(h, stato);\n"
                + "  IF stato <> 'COMPLETED' THEN\n"
                + "    RAISE_APPLICATION_ERROR(-20001, 'Data Pump: ' || stato);\n  END IF;\n"
                + "EXCEPTION WHEN OTHERS THEN\n"
                + "  IF h IS NOT NULL AND NOT avviato THEN\n"
                + "    BEGIN DBMS_DATAPUMP.STOP_JOB(h, 1, 0); EXCEPTION WHEN OTHERS THEN NULL; END;\n  END IF;\n"
                + "  RAISE;\nEND;");
    }

    @Override
    public AdminStatement exporting(Export e) {
        require(!e.directory().isBlank() && !e.file().isBlank());
        StringBuilder setup = new StringBuilder(file(e.file(), e.directory(), null))
                .append(file(logName(e.file()), e.directory(), "KU$_FILE_TYPE_LOG_FILE"))
                .append(filters(e.scope(), e.schema(), e.names())).append(content(e.content()));
        if (!e.where().isBlank()) {
            setup.append("  DBMS_DATAPUMP.DATA_FILTER(h, 'SUBQUERY', ").append(literal(e.where().strip()))
                    .append(");\n");
        }
        return block("EXPORT", mode(e.scope()), e.jobName(), setup.toString());
    }

    @Override
    public AdminStatement importing(Import i) {
        require(!i.directory().isBlank() && !i.file().isBlank());
        StringBuilder setup = new StringBuilder(file(i.file(), i.directory(), null))
                .append(file("imp_" + logName(i.file()), i.directory(), "KU$_FILE_TYPE_LOG_FILE"))
                .append(filters(i.scope(), i.schema(), i.names())).append(content(i.content()));
        remap(setup, "REMAP_SCHEMA", i.fromSchema(), i.toSchema());
        remap(setup, "REMAP_TABLESPACE", i.fromTablespace(), i.toTablespace());
        setup.append("  DBMS_DATAPUMP.SET_PARAMETER(h, 'TABLE_EXISTS_ACTION', ")
                .append(literal(i.tableAction().name())).append(");\n");
        return block("IMPORT", mode(i.scope()), i.jobName(), setup.toString());
    }

    private static void remap(StringBuilder setup, String what, String from, String to) {
        if (!from.isBlank() && !to.isBlank()) {
            setup.append("  DBMS_DATAPUMP.METADATA_REMAP(h, '").append(what).append("', ")
                    .append(literal(name(from))).append(", ").append(literal(name(to))).append(");\n");
        }
    }

    @Override
    public AdminStatement ddl(String directory, String file, String sqlFile, String jobName) {
        require(!directory.isBlank() && !file.isBlank() && !sqlFile.isBlank());
        return block("SQL_FILE", "FULL", jobName, file(file, directory, null)
                + file(sqlFile, directory, "KU$_FILE_TYPE_SQL_FILE"));
    }

    @Override
    public AdminStatement job(Job job, JobAction action) {
        String verb = switch (action) {
            case SUSPEND -> "  DBMS_DATAPUMP.STOP_JOB(h, immediate => 0, keep_master => 1);\n";
            case RESUME -> "  DBMS_DATAPUMP.START_JOB(h);\n  DBMS_DATAPUMP.DETACH(h);\n";
            case KILL -> "  DBMS_DATAPUMP.STOP_JOB(h, immediate => 1, keep_master => 0);\n";
        };
        return AdminStatement.of("DECLARE\n  h NUMBER;\nBEGIN\n  h := DBMS_DATAPUMP.ATTACH(" + literal(job.name())
                + ", " + literal(job.owner()) + ");\n" + verb + "END;");
    }

    @Override
    public String jobsQuery() {
        return "SELECT USER, job_name, operation, job_mode, state FROM user_datapump_jobs";
    }

    @Override
    public String parameterFile(Export e) {
        StringBuilder out = parameters(e.scope(), e.schema(), e.names(), e.directory(), e.file(), e.jobName());
        out.append("LOGFILE=").append(logName(e.file())).append('\n');
        if (e.content() != Content.ALL) {
            out.append("CONTENT=").append(e.content() == Content.DATA ? "DATA_ONLY" : "METADATA_ONLY").append('\n');
        }
        if (!e.where().isBlank()) {
            out.append("QUERY=\"").append(e.where().strip()).append("\"\n");
        }
        return out.toString();
    }

    @Override
    public String parameterFile(Import i) {
        StringBuilder out = parameters(i.scope(), i.schema(), i.names(), i.directory(), i.file(), i.jobName());
        out.append("LOGFILE=imp_").append(logName(i.file())).append('\n');
        if (i.content() != Content.ALL) {
            out.append("CONTENT=").append(i.content() == Content.DATA ? "DATA_ONLY" : "METADATA_ONLY").append('\n');
        }
        if (!i.fromSchema().isBlank() && !i.toSchema().isBlank()) {
            out.append("REMAP_SCHEMA=").append(name(i.fromSchema())).append(':').append(name(i.toSchema()))
                    .append('\n');
        }
        if (!i.fromTablespace().isBlank() && !i.toTablespace().isBlank()) {
            out.append("REMAP_TABLESPACE=").append(name(i.fromTablespace())).append(':')
                    .append(name(i.toTablespace())).append('\n');
        }
        return out.append("TABLE_EXISTS_ACTION=").append(i.tableAction().name()).append('\n').toString();
    }

    private static StringBuilder parameters(Scope scope, String schema, List<String> names, String directory,
            String file, String job) {
        StringBuilder out = new StringBuilder("DIRECTORY=").append(directory).append("\nDUMPFILE=").append(file)
                .append("\nJOB_NAME=").append(name(job)).append('\n');
        switch (scope) {
            case FULL -> out.append("FULL=YES\n");
            case SCHEMAS -> out.append("SCHEMAS=")
                    .append(names.stream().map(OracleDataPump::name).collect(Collectors.joining(","))).append('\n');
            case TABLES -> out.append("TABLES=").append(names.stream().map(n -> name(schema) + "." + name(n))
                    .collect(Collectors.joining(","))).append('\n');
        }
        return out;
    }

    private static List<String> column(Connection c, String sql, String... parameters) throws SQLException {
        List<String> out = new ArrayList<>();
        try (PreparedStatement st = c.prepareStatement(sql)) {
            for (int i = 0; i < parameters.length; i++) {
                st.setString(i + 1, parameters[i]);
            }
            try (ResultSet rs = st.executeQuery()) {
                while (rs.next()) {
                    out.add(rs.getString(1));
                }
            }
        }
        return out;
    }

    @Override
    public List<String> directories(Connection c) throws SQLException {
        return column(c, "SELECT directory_name FROM all_directories ORDER BY 1");
    }

    @Override
    public Map<String, Access> directoryAccess(Connection c) {
        Map<String, Access> out = new LinkedHashMap<>();
        String mine = "(p.grantee IN (USER, 'PUBLIC') OR p.grantee IN (SELECT role FROM session_roles))";
        String any = "EXISTS (SELECT 1 FROM session_privs WHERE privilege = 'CREATE ANY DIRECTORY')";
        try (PreparedStatement st = c.prepareStatement("SELECT d.directory_name, "
                + "CASE WHEN " + any + " THEN 1 ELSE MAX(CASE p.privilege WHEN 'READ' THEN 1 ELSE 0 END) END, "
                + "CASE WHEN " + any + " THEN 1 ELSE MAX(CASE p.privilege WHEN 'WRITE' THEN 1 ELSE 0 END) END "
                + "FROM all_directories d LEFT JOIN all_tab_privs p ON p.table_name = d.directory_name AND " + mine
                + " GROUP BY d.directory_name");
                ResultSet rs = st.executeQuery()) {
            while (rs.next()) {
                out.put(rs.getString(1), new Access(rs.getInt(2) == 1, rs.getInt(3) == 1));
            }
        } catch (SQLException e) {
            return Map.of();
        }
        return out;
    }

    @Override
    public boolean runsWithRman(String script) {
        return OracleRestore.runsWithRman(script);
    }

    @Override
    public java.util.Optional<String> lossQuery(String script) {
        return OracleRestore.lossQuery(script);
    }

    @Override
    public String rmanConnect(String jdbcUrl, String user, char[] password, boolean sysdba) {
        if (user.isBlank()) {
            return "CONNECT TARGET /";
        }
        String pwd = new String(password);
        int at = jdbcUrl.indexOf('@');
        // Virgolette e a capo non si possono citare nella stringa di connessione di RMAN.
        require(at >= 0 && pwd.indexOf('"') < 0 && pwd.indexOf('\n') < 0 && pwd.indexOf('\'') < 0
                && user.indexOf('"') < 0 && user.indexOf('\'') < 0);
        return "CONNECT TARGET '" + user + "/\"" + pwd + "\"@" + jdbcUrl.substring(at + 1)
                + (sysdba ? " AS SYSDBA" : " AS SYSBACKUP") + "'";
    }

    private static final Pattern CREATE_TABLE = Pattern.compile(
            "(?m)^\\s*CREATE (?:GLOBAL TEMPORARY )?TABLE \"([^\"]+)\"\\.\"([^\"]+)\"");

    @Override
    public List<String> tablesInDdl(String ddl) {
        List<String> out = new ArrayList<>();
        Matcher m = CREATE_TABLE.matcher(ddl);
        while (m.find()) {
            out.add(m.group(1) + "." + m.group(2));
        }
        return out.stream().distinct().toList();
    }

    @Override
    public List<String> schemas(Connection c) throws SQLException {
        return column(c, "SELECT username FROM all_users ORDER BY 1");
    }

    @Override
    public List<String> tables(Connection c, String schema) throws SQLException {
        return column(c, "SELECT table_name FROM all_tables WHERE owner = ? ORDER BY 1", name(schema));
    }

    @Override
    public Optional<Long> estimateMegabytes(Connection c, List<String> schemas) {
        String where = schemas.isEmpty() ? "" : " WHERE owner " + in(schemas);
        try {
            List<String> sum = column(c, "SELECT CEIL(NVL(SUM(bytes), 0) / 1048576) FROM dba_segments" + where);
            return Optional.of(Long.parseLong(sum.getFirst()));
        } catch (SQLException e) {
            // Senza il permesso sulle viste dba_ la stima non c'è.
            return Optional.empty();
        }
    }

    @Override
    public List<Job> jobs(Connection c) throws SQLException {
        try {
            return jobs(c, "SELECT owner_name, job_name, operation, job_mode, state FROM dba_datapump_jobs");
        } catch (SQLException e) {
            return jobs(c, jobsQuery());
        }
    }

    private static List<Job> jobs(Connection c, String sql) throws SQLException {
        List<Job> out = new ArrayList<>();
        try (PreparedStatement st = c.prepareStatement(sql); ResultSet rs = st.executeQuery()) {
            while (rs.next()) {
                out.add(new Job(rs.getString(1), rs.getString(2), strip(rs.getString(3)), strip(rs.getString(4)),
                        strip(rs.getString(5))));
            }
        }
        return out;
    }

    private static String strip(String value) {
        return value == null ? "" : value.strip();
    }

    @Override
    public Optional<Integer> percent(Connection c, String jobName) throws SQLException {
        List<String> done = column(c, "SELECT TRUNC(sofar * 100 / totalwork) FROM v$session_longops "
                + "WHERE opname = ? AND totalwork > 0 AND sofar <= totalwork ORDER BY start_time DESC", name(jobName));
        return done.isEmpty() ? Optional.empty() : Optional.of(Integer.parseInt(done.getFirst()));
    }

    @Override
    public String readFile(Connection c, String directory, String file) throws SQLException {
        try (CallableStatement st = c.prepareCall("DECLARE\n  f BFILE := BFILENAME(?, ?);\n  t CLOB;\n"
                + "  d INTEGER := 1;\n  s INTEGER := 1;\n  l INTEGER := 0;\n  w INTEGER;\nBEGIN\n"
                + "  DBMS_LOB.CREATETEMPORARY(t, TRUE);\n  DBMS_LOB.FILEOPEN(f, DBMS_LOB.FILE_READONLY);\n"
                + "  IF DBMS_LOB.GETLENGTH(f) > 0 THEN\n"
                + "    DBMS_LOB.LOADCLOBFROMFILE(t, f, DBMS_LOB.LOBMAXSIZE, d, s, 0, l, w);\n  END IF;\n"
                + "  DBMS_LOB.FILECLOSE(f);\n  ? := t;\nEND;")) {
            st.setString(1, name(directory));
            st.setString(2, file);
            st.registerOutParameter(3, Types.CLOB);
            st.execute();
            String text = st.getString(3);
            return text == null ? "" : text;
        }
    }

    @Override
    public String rmanScript(RmanTemplate template, String tablespace) {
        String what = switch (template) {
            case FULL -> "BACKUP DATABASE PLUS ARCHIVELOG;";
            case INCREMENTAL_0 -> "BACKUP INCREMENTAL LEVEL 0 DATABASE;";
            case INCREMENTAL_1 -> "BACKUP INCREMENTAL LEVEL 1 DATABASE;";
            case ARCHIVELOG -> "BACKUP ARCHIVELOG ALL;";
            case TABLESPACE -> {
                require(!tablespace.isBlank() && tablespace.strip().matches("[\\w$#]+"));
                yield "BACKUP TABLESPACE " + tablespace.strip() + ";";
            }
        };
        return "# rman target / @script.rman\nRUN {\n  " + what + "\n}\nLIST BACKUP SUMMARY;\n";
    }

    @Override
    public String rmanHistoryQuery() {
        return "SELECT TO_CHAR(start_time, 'YYYY-MM-DD HH24:MI') AS inizio, input_type AS tipo, status AS esito, "
                + "output_bytes_display AS scritto FROM v$rman_backup_job_details ORDER BY start_time DESC";
    }

    @Override
    public String rmanUncoveredQuery() {
        return "SELECT f.file_name AS scoperto, f.tablespace_name FROM dba_data_files f WHERE NOT EXISTS "
                + "(SELECT 1 FROM v$backup_datafile b WHERE b.file# = f.file_id) ORDER BY 1";
    }
}
