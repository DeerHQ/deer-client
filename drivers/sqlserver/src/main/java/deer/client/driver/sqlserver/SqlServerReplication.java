package deer.client.driver.sqlserver;

import static deer.client.db.admin.ToolKit.change;
import static deer.client.db.admin.ToolKit.view;
import static deer.client.db.admin.ToolText.*;

import deer.client.db.admin.InstanceAction;
import deer.client.db.admin.ToolArea;
import java.util.List;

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
                        + "WHEN 1 THEN 'subscribed' ELSE 'active' END AS STATE, st.undelivered AS PENDING_COMMANDS "
                        + "FROM distribution.dbo.MSsubscriptions s "
                        + "JOIN distribution.dbo.MSpublications p ON p.publication_id = s.publication_id "
                        + "JOIN sys.servers srv ON srv.server_id = s.subscriber_id "
                        + "OUTER APPLY (SELECT SUM(d.UndelivCmdsInDistDB) AS undelivered "
                        + "FROM distribution.dbo.MSdistribution_status d WHERE d.agent_id = s.agent_id) st "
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
            case "repl.publications" -> List.of(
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
                        return List.of("EXEC " + db + ".sys.sp_dropsubscription @publication = "
                                        + n(r.get("PUBLICATION")) + ", @article = N'all', @subscriber = N'all';",
                                "EXEC " + db + ".sys.sp_droppublication @publication = " + n(r.get("PUBLICATION"))
                                        + ";");
                    }));
            case "repl.subscriptions" -> List.of(change("repl.reinit", REPL_REINIT, REPL_REINIT_NOTE, true,
                    "SUBSCRIBER_DB", (r, v) -> List.of("EXEC " + plugin.quoteIdentifier(r.get("PUBLISHER_DB"))
                            + ".sys.sp_reinitsubscription @publication = " + n(r.get("PUBLICATION"))
                            + ", @subscriber = " + n(r.get("SUBSCRIBER")) + ", @destination_db = "
                            + n(r.get("SUBSCRIBER_DB")) + ";")));
            default -> List.of();
        };
    }

    private static String n(String text) {
        return "N'" + text.replace("'", "''") + "'";
    }
}
