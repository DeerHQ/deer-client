package deer.client.driver.sqlserver;

import static deer.client.db.admin.ToolKit.change;
import static deer.client.db.admin.ToolKit.query;
import static deer.client.db.admin.ToolKit.view;
import static deer.client.db.admin.ToolText.*;

import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.InstanceAction;
import deer.client.db.admin.ToolArea;
import deer.client.db.admin.ToolText;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** La replica: distributore, pubblicazioni, sottoscrizioni, agenti, comandi in attesa e token di prova. */
final class SqlServerReplication {
    private SqlServerReplication() {}

    static ToolArea area() {
        return new ToolArea("repl", REPL.text(), List.of(
                view("repl.distributor", REPL_DISTRIBUTOR, REPL_HELP, "EXEC sp_get_distributor"),
                view("repl.publications", REPL_PUBLICATIONS, REPL_HELP, "SELECT p.publisher_db AS PUBLISHER_DB, "
                        + "p.publication AS PUBLICATION, CASE p.publication_type WHEN 0 THEN 'transactional' "
                        + "WHEN 1 THEN 'snapshot' ELSE 'merge' END AS TYPE, a.article AS ARTICLE, "
                        + "a.source_owner AS SOURCE_SCHEMA, a.source_object AS SOURCE_TABLE "
                        + "FROM distribution.dbo.MSpublications p LEFT JOIN distribution.dbo.MSarticles a "
                        + "ON a.publication_id = p.publication_id AND a.publisher_id = p.publisher_id ORDER BY 1, 2, 4"),
                view("repl.subscriptions", REPL_SUBSCRIPTIONS, REPL_HELP, "SELECT DISTINCT p.publisher_db AS "
                        + "PUBLISHER_DB, p.publication AS PUBLICATION, srv.name AS SUBSCRIBER, "
                        + "s.subscriber_db AS SUBSCRIBER_DB, CASE s.status WHEN 0 THEN 'inactive' "
                        + "WHEN 1 THEN 'subscribed' ELSE 'active' END AS STATE, st.undelivered AS PENDING_COMMANDS, "
                        + "'transactional' AS TYPE "
                        + "FROM distribution.dbo.MSsubscriptions s "
                        + "JOIN distribution.dbo.MSpublications p ON p.publication_id = s.publication_id "
                        + "JOIN sys.servers srv ON srv.server_id = s.subscriber_id "
                        + "OUTER APPLY (SELECT SUM(d.UndelivCmdsInDistDB) AS undelivered "
                        + "FROM distribution.dbo.MSdistribution_status d WHERE d.agent_id = s.agent_id) st "
                        + "UNION ALL SELECT p.publisher_db, p.publication, m.subscriber, m.subscriber_db, "
                        + "CASE m.status WHEN 0 THEN 'inactive' WHEN 1 THEN 'subscribed' ELSE 'active' END, NULL, "
                        + "'merge' FROM distribution.dbo.MSmerge_subscriptions m "
                        + "JOIN distribution.dbo.MSpublications p ON p.publication_id = m.publication_id "
                        + "ORDER BY 1, 2, 3"),
                view("repl.errors", REPL_ERRORS, REPL_HELP, "SELECT TOP 500 h.time AS TIME, a.name AS AGENT, "
                        + "(SELECT TOP 1 art.article FROM distribution.dbo.MSrepl_commands c "
                        + "JOIN distribution.dbo.MSarticles art ON art.article_id = c.article_id "
                        + "WHERE c.xact_seqno = e.xact_seqno AND c.command_id = e.command_id) AS ARTICLE, h.comments AS COMMENTS, e.error_code AS ERROR_CODE, "
                        + "e.error_text AS ERROR_TEXT FROM distribution.dbo.MSdistribution_history h "
                        + "JOIN distribution.dbo.MSdistribution_agents a ON a.id = h.agent_id "
                        + "LEFT JOIN distribution.dbo.MSrepl_errors e ON e.id = h.error_id "
                        + "ORDER BY h.time DESC"),
                view("repl.tokens", REPL_TOKENS, REPL_HELP, "SELECT TOP 200 p.publisher_db AS PUBLISHER_DB, "
                        + "p.publication AS PUBLICATION, t.publisher_commit AS SENT, "
                        + "DATEDIFF(ms, t.publisher_commit, t.distributor_commit) AS TO_DISTRIBUTOR_MS, "
                        + "DATEDIFF(ms, t.distributor_commit, h.subscriber_commit) AS TO_SUBSCRIBER_MS "
                        + "FROM distribution.dbo.MStracer_tokens t "
                        + "JOIN distribution.dbo.MSpublications p ON p.publication_id = t.publication_id "
                        + "LEFT JOIN distribution.dbo.MStracer_history h ON h.parent_tracer_id = t.tracer_id "
                        + "ORDER BY t.publisher_commit DESC")));
    }

    static List<InstanceAction> actions(String viewId, SqlServerPlugin plugin) {
        return switch (viewId) {
            case "repl.distributor" -> distributor();
            case "repl.publications" -> java.util.stream.Stream.concat(more(plugin).stream(), java.util.stream.Stream.of(
                    change("repl.token", REPL_TOKEN, REPL_TOKEN_NOTE, true, null, (r, v) -> List.of(
                            "EXEC " + plugin.quoteIdentifier(r.get("PUBLISHER_DB"))
                                    + ".sys.sp_posttracertoken @publication = " + n(r.get("PUBLICATION")) + ";")),
                    change("repl.create", REPL_CREATE, REPL_CREATE_NOTE, false, null, (r, v) -> {
                        String db = plugin.quoteIdentifier(v.get(0));
                        return List.of(
                                "EXEC sp_replicationdboption @dbname = " + n(v.get(0))
                                        + ", @optname = N'publish', @value = N'true';",
                                "EXEC " + db + ".sys.sp_addpublication @publication = " + n(v.get(1))
                                        + ", @repl_freq = N'continuous', @status = N'active', "
                                        + "@independent_agent = N'true';",
                                "EXEC " + db + ".sys.sp_addpublication_snapshot @publication = " + n(v.get(1)) + ";",
                                "EXEC " + db + ".sys.sp_addarticle @publication = " + n(v.get(1)) + ", @article = "
                                        + n(v.get(3)) + ", @source_owner = " + n(v.get(2)) + ", @source_object = "
                                        + n(v.get(3)) + ";");
                    }, DATABASE, PUBLICATION, SCHEMA, TABLE),
                    change("repl.subscribe", REPL_SUBSCRIBE, REPL_SUBSCRIBE_NOTE, true, null, (r, v) -> {
                        String db = plugin.quoteIdentifier(r.get("PUBLISHER_DB"));
                        String common = "@publication = " + n(r.get("PUBLICATION")) + ", @subscriber = " + n(v.get(0));
                        return List.of(
                                "EXEC " + db + ".sys.sp_addsubscription " + common + ", @destination_db = "
                                        + n(v.get(1)) + ", @subscription_type = N'push';",
                                "EXEC " + db + ".sys.sp_addpushsubscription_agent " + common + ", @subscriber_db = "
                                        + n(v.get(1)) + ";",
                                "EXEC " + db + ".sys.sp_startpublication_snapshot @publication = "
                                        + n(r.get("PUBLICATION")) + ";");
                    }, SUBSCRIBER, SUBSCRIBER_DB),
                    change("repl.drop", REPL_DROP, REPL_DROP_NOTE, true, "PUBLICATION", (r, v) -> {
                        String db = plugin.quoteIdentifier(r.get("PUBLISHER_DB"));
                        if ("merge".equals(r.get("TYPE"))) {
                            return List.of("EXEC " + db + ".sys.sp_dropmergesubscription @publication = "
                                            + n(r.get("PUBLICATION")) + ", @subscriber = N'all', "
                                            + "@subscriber_db = N'all', @subscription_type = N'both';",
                                    "EXEC " + db + ".sys.sp_dropmergepublication @publication = "
                                            + n(r.get("PUBLICATION")) + ";");
                        }
                        return List.of("EXEC " + db + ".sys.sp_dropsubscription @publication = "
                                        + n(r.get("PUBLICATION")) + ", @article = N'all', @subscriber = N'all';",
                                "EXEC " + db + ".sys.sp_droppublication @publication = " + n(r.get("PUBLICATION"))
                                        + ";");
                    }))).toList();
            case "repl.subscriptions" -> List.of(change("repl.reinit", REPL_REINIT, REPL_REINIT_NOTE, true,
                    "SUBSCRIBER_DB", (r, v) -> List.of("EXEC " + plugin.quoteIdentifier(r.get("PUBLISHER_DB"))
                            + ".sys.sp_reinit" + ("merge".equals(r.get("TYPE")) ? "merge" : "")
                            + "subscription @publication = " + n(r.get("PUBLICATION"))
                            + ", @subscriber = " + n(r.get("SUBSCRIBER"))
                            + ("merge".equals(r.get("TYPE")) ? ", @subscriber_db = " : ", @destination_db = ")
                            + n(r.get("SUBSCRIBER_DB")) + ";")));
            default -> List.of();
        };
    }

    private static List<InstanceAction> distributor() {
        String me = "DECLARE @s sysname = @@SERVERNAME;\n";
        return List.of(
                change("repl.distOn", REPL_DIST_ON, REPL_DIST_ON_NOTE, false, null, (r, v) -> List.of(
                        me + "EXEC sp_adddistributor @distributor = @s;",
                        "EXEC sp_adddistributiondb @database = N'distribution', @security_mode = 1;",
                        me + "EXEC sp_adddistpublisher @publisher = @s, @distribution_db = N'distribution', "
                                + "@security_mode = 1" + (v.get(0).isBlank() ? "" : ", @working_directory = "
                                        + n(v.get(0))) + ";"), WORK_DIRECTORY_OPT),
                change("repl.distOff", REPL_DIST_OFF, REPL_DIST_OFF_NOTE, false, null, (r, v) -> List.of(
                        me + "EXEC sp_dropdistpublisher @publisher = @s;",
                        "EXEC sp_dropdistributiondb @database = N'distribution';",
                        "EXEC sp_dropdistributor;")));
    }

    private static List<InstanceAction> more(SqlServerPlugin plugin) {
        List<InstanceAction> list = new ArrayList<>();
        list.add(change("repl.snapshot", REPL_SNAPSHOT, REPL_CREATE_NOTE, false, null, (r, v) -> {
            String db = plugin.quoteIdentifier(v.get(0));
            return List.of(
                    "EXEC sp_replicationdboption @dbname = " + n(v.get(0))
                            + ", @optname = N'publish', @value = N'true';",
                    "EXEC " + db + ".sys.sp_addpublication @publication = " + n(v.get(1))
                            + ", @repl_freq = N'snapshot', @status = N'active', @independent_agent = N'true';",
                    "EXEC " + db + ".sys.sp_addpublication_snapshot @publication = " + n(v.get(1)) + ";",
                    "EXEC " + db + ".sys.sp_addarticle @publication = " + n(v.get(1)) + ", @article = "
                            + n(v.get(3)) + ", @source_owner = " + n(v.get(2)) + ", @source_object = "
                            + n(v.get(3)) + ";");
        }, DATABASE, PUBLICATION, SCHEMA, TABLE));
        list.add(change("repl.merge", REPL_MERGE, REPL_MERGE_NOTE, false, null, (r, v) -> {
            String db = plugin.quoteIdentifier(v.get(0));
            return List.of(
                    "EXEC sp_replicationdboption @dbname = " + n(v.get(0))
                            + ", @optname = N'merge publish', @value = N'true';",
                    "EXEC " + db + ".sys.sp_addmergepublication @publication = " + n(v.get(1)) + ";",
                    "EXEC " + db + ".sys.sp_addpublication_snapshot @publication = " + n(v.get(1)) + ";",
                    "EXEC " + db + ".sys.sp_addmergearticle @publication = " + n(v.get(1)) + ", @article = "
                            + n(v.get(3)) + ", @source_owner = " + n(v.get(2)) + ", @source_object = "
                            + n(v.get(3)) + ";");
        }, DATABASE, PUBLICATION, SCHEMA, TABLE));
        list.add(change("repl.mergeSubscribe", REPL_MERGE_SUBSCRIBE, REPL_SUBSCRIBE_NOTE, true, null, (r, v) -> {
            String db = plugin.quoteIdentifier(r.get("PUBLISHER_DB"));
            String common = "@publication = " + n(r.get("PUBLICATION")) + ", @subscriber = " + n(v.get(0))
                    + ", @subscriber_db = " + n(v.get(1));
            return List.of(
                    "EXEC " + db + ".sys.sp_addmergesubscription " + common + ", @subscription_type = N'push';",
                    "EXEC " + db + ".sys.sp_addmergepushsubscription_agent " + common + ";",
                    "EXEC " + db + ".sys.sp_startpublication_snapshot @publication = " + n(r.get("PUBLICATION"))
                            + ";");
        }, SUBSCRIBER, SUBSCRIBER_DB));
        list.add(change("repl.p2p", REPL_P2P, REPL_P2P_NOTE, false, null, (r, v) -> {
            String db = plugin.quoteIdentifier(v.get(0));
            return List.of(
                    "EXEC sp_replicationdboption @dbname = " + n(v.get(0))
                            + ", @optname = N'publish', @value = N'true';",
                    "EXEC " + db + ".sys.sp_addpublication @publication = " + n(v.get(1))
                            + ", @repl_freq = N'continuous', @status = N'active', @independent_agent = N'true', "
                            + "@enabled_for_p2p = N'true', @allow_initialize_from_backup = N'true';",
                    "EXEC " + db + ".sys.sp_configure_peerconflictdetection @publication = " + n(v.get(1))
                            + ", @action = N'enable', @originator_id = " + SqlServerAvailability.number(v.get(4))
                            + ";",
                    "EXEC " + db + ".sys.sp_addarticle @publication = " + n(v.get(1)) + ", @article = "
                            + n(v.get(3)) + ", @source_owner = " + n(v.get(2)) + ", @source_object = "
                            + n(v.get(3)) + ";");
        }, DATABASE, PUBLICATION, SCHEMA, TABLE, NODE_ID));
        list.add(change("repl.peer", REPL_ADD_PEER, REPL_ADD_PEER_NOTE, true, null, (r, v) -> {
            String db = plugin.quoteIdentifier(r.get("PUBLISHER_DB"));
            String common = "@publication = " + n(r.get("PUBLICATION")) + ", @subscriber = " + n(v.get(0));
            return List.of(
                    "EXEC " + db + ".sys.sp_addsubscription " + common + ", @destination_db = " + n(v.get(1))
                            + ", @subscription_type = N'push', @sync_type = N'replication support only';",
                    "EXEC " + db + ".sys.sp_addpushsubscription_agent " + common + ", @subscriber_db = "
                            + n(v.get(1)) + ";");
        }, SUBSCRIBER, SUBSCRIBER_DB));
        list.add(change("repl.filter", REPL_FILTER, REPL_FILTER_NOTE, true, null,
                (r, v) -> {
                    Map<String, String> row = new java.util.HashMap<>(r);
                    if (!v.get(0).isBlank()) {
                        row.put("ARTICLE", v.get(0).strip());
                    }
                    return filters(plugin, row, v.get(1), v.get(2));
                }, ARTICLE_OPT, ROW_FILTER_OPT, EXCLUDED_COLUMNS_OPT));
        list.add(secret("repl.agents", REPL_AGENTS, REPL_AGENTS_NOTE, List.of(AGENT_ACCOUNT, SECRET_PASSWORD),
                (r, v, password) -> {
                    String db = plugin.quoteIdentifier(r.get("PUBLISHER_DB"));
                    String job = "@job_login = " + n(v.get(0)) + ", @job_password = " + password;
                    return List.of(
                            "EXEC " + db + ".sys.sp_addlogreader_agent " + job + ", @publisher_security_mode = 1;",
                            "EXEC " + db + ".sys.sp_changepublication_snapshot @publication = "
                                    + n(r.get("PUBLICATION")) + ", " + job + ", @publisher_security_mode = 1;");
                }));
        list.add(secret("repl.subscribeAs", REPL_SUBSCRIBE_AS, REPL_SUBSCRIBE_NOTE,
                List.of(SUBSCRIBER, SUBSCRIBER_DB, AGENT_ACCOUNT, SECRET_PASSWORD), (r, v, password) -> {
                    String db = plugin.quoteIdentifier(r.get("PUBLISHER_DB"));
                    String common = "@publication = " + n(r.get("PUBLICATION")) + ", @subscriber = " + n(v.get(0));
                    return List.of(
                            "EXEC " + db + ".sys.sp_addsubscription " + common + ", @destination_db = "
                                    + n(v.get(1)) + ", @subscription_type = N'push';",
                            "EXEC " + db + ".sys.sp_addpushsubscription_agent " + common + ", @subscriber_db = "
                                    + n(v.get(1)) + ", @job_login = " + n(v.get(2)) + ", @job_password = " + password
                                    + ", @subscriber_security_mode = 1;");
                }));
        list.add(query("repl.script", REPL_SCRIPT, true,
                (r, v) -> script(plugin, r.get("PUBLISHER_DB"), r.get("PUBLICATION"))));
        return list;
    }

    /** Filtro sulle righe e colonne escluse di un articolo, poi la vista che li applica. */
    static List<String> filters(SqlServerPlugin plugin, Map<String, String> row, String where, String columns) {
        String db = plugin.quoteIdentifier(row.get("PUBLISHER_DB"));
        String article = "@publication = " + n(row.get("PUBLICATION")) + ", @article = " + n(row.get("ARTICLE"));
        String invalidate = ", @force_invalidate_snapshot = 1, @force_reinit_subscription = 1";
        boolean merge = "merge".equals(row.get("TYPE"));
        List<String> sql = new ArrayList<>();
        for (String column : columns.split(",")) {
            if (!column.isBlank()) {
                sql.add("EXEC " + db + ".sys." + (merge ? "sp_mergearticlecolumn " : "sp_articlecolumn ") + article
                        + ", @column = " + n(column.strip()) + ", @operation = N'drop'" + invalidate + ";");
            }
        }
        if (merge) {
            if (!where.isBlank()) {
                sql.add("EXEC " + db + ".sys.sp_changemergearticle " + article
                        + ", @property = N'subset_filterclause', @value = " + n(where) + invalidate + ";");
            }
            return sql;
        }
        String clause = where.isBlank() ? "" : ", @filter_clause = " + n(where);
        if (!where.isBlank()) {
            sql.add("EXEC " + db + ".sys.sp_articlefilter " + article + ", @filter_name = "
                    + n("FLTR_" + row.get("ARTICLE")) + clause + invalidate + ";");
        }
        if (!sql.isEmpty()) {
            sql.add("EXEC " + db + ".sys.sp_articleview " + article + ", @view_name = "
                    + n("SYNC_" + row.get("ARTICLE")) + clause + invalidate + ";");
        }
        return sql;
    }

    /** Lo script che ricrea la pubblicazione, diviso per server e senza password: lo compone il server. */
    static String script(SqlServerPlugin plugin, String database, String publication) {
        String db = plugin.quoteIdentifier(database);
        String run = "N'EXEC " + db.replace("'", "''") + ".sys.";
        String from = "FROM " + db + ".dbo.syspublications p ";
        String where = " WHERE p.name = " + n(publication) + "\n";
        String articles = from + "JOIN " + db + ".dbo.sysarticles a ON a.pubid = p.pubid ";
        String subscriptions = articles + "JOIN " + db + ".dbo.syssubscriptions s ON s.artid = a.artid ";
        String remote = " WHERE s.srvid >= 0 AND p.name = " + n(publication) + "\n";
        String pub = "@publication = N' + QUOTENAME(p.name, '''')";
        return "SELECT script FROM (\n"
                + "SELECT 1 AS step, N'-- publisher: ' + @@SERVERNAME AS script\n"
                + "UNION ALL SELECT 2, N'EXEC sp_replicationdboption @dbname = ' + QUOTENAME(" + n(database)
                + ", '''') + N', @optname = N''publish'', @value = N''true'';'\n"
                + "UNION ALL SELECT 3, " + run + "sp_addpublication " + pub
                + " + N', @repl_freq = ' + CASE p.repl_freq WHEN 0 THEN N'N''continuous''' ELSE N'N''snapshot''' END"
                + " + N', @status = N''active'', @independent_agent = N''true'';' " + from + where
                + "UNION ALL SELECT 4, " + run + "sp_addpublication_snapshot " + pub + " + N';' " + from + where
                + "UNION ALL SELECT 5, " + run + "sp_addarticle " + pub
                + " + N', @article = N' + QUOTENAME(a.name, '''') + N', @source_owner = N' + "
                + "QUOTENAME(OBJECT_SCHEMA_NAME(a.objid, DB_ID(" + n(database) + ")), '''') + "
                + "N', @source_object = N' + QUOTENAME(OBJECT_NAME(a.objid, DB_ID(" + n(database) + ")), '''') + "
                + "ISNULL(N', @filter_clause = N''' + REPLACE(CAST(a.filter_clause AS nvarchar(max)), N'''', N'''''')"
                + " + N'''', N'') + N';' " + articles + where
                + "UNION ALL SELECT DISTINCT 6, " + run + "sp_addsubscription " + pub
                + " + N', @subscriber = N' + QUOTENAME(s.srvname, '''') + N', @destination_db = N' + "
                + "QUOTENAME(s.dest_db, '''') + N', @subscription_type = N''push'';' " + subscriptions + remote
                + "UNION ALL SELECT DISTINCT 7, " + run + "sp_addpushsubscription_agent " + pub
                + " + N', @subscriber = N' + QUOTENAME(s.srvname, '''') + N', @subscriber_db = N' + "
                + "QUOTENAME(s.dest_db, '''') + N';' " + subscriptions + remote
                + "UNION ALL SELECT DISTINCT 8, N'-- subscriber: ' + s.srvname + N' (' + s.dest_db + N')' "
                + subscriptions + remote + ") x ORDER BY step";
    }

    /** Un'azione con la password per ultima fra i campi: le istruzioni la portano mascherata nell'anteprima. */
    private static InstanceAction secret(String id, ToolText label, ToolText note, List<ToolText> fields,
            Secret sql) {
        return new InstanceAction(id, label.text(), note.text(), true, fields.stream()
                .map(f -> new InstanceAction.Field(f.text(), f == SECRET_PASSWORD)).toList(), null, null, (r, v) -> {
                    String value = v.get(fields.size() - 1);
                    List<String> shown = sql.apply(r, v, "N'" + AdminStatement.MASK + "'");
                    List<String> real = sql.apply(r, v, n(value));
                    List<AdminStatement> out = new ArrayList<>();
                    for (int i = 0; i < real.size(); i++) {
                        out.add(new AdminStatement(real.get(i), shown.get(i),
                                List.of(value.replace("'", "''"), value)));
                    }
                    return out;
                });
    }

    private interface Secret {
        List<String> apply(Map<String, String> row, List<String> values, String password);
    }

    private static String n(String text) {
        return "N'" + text.replace("'", "''") + "'";
    }
}
