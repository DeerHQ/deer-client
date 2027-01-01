package deer.client.driver.oracle;

import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import deer.client.sql.review.CodeLanguage;
import deer.client.sql.review.CodeRule;
import deer.client.sql.review.CodeUnit;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * La lettura del PL/SQL sui token: routine, dichiarazioni e blocchi. Non è un
 * compilatore: ciò che non torna (blocchi non chiusi, forme non previste) si
 * dichiara non analizzato, mai corretto.
 */
public final class PlsqlLanguage implements CodeLanguage {
    private static final Set<String> SQL_STARTS = Set.of("SELECT", "INSERT", "UPDATE", "DELETE", "MERGE", "WITH");
    private static final Set<String> SQL_AFTER = Set.of(";", "BEGIN", "THEN", "ELSE", "LOOP");

    @Override
    public String id() {
        return "plsql";
    }

    @Override
    public List<CodeRule> rules() {
        return PlsqlRules.ALL;
    }

    @Override
    public Parsed parse(String text) {
        return new Reader(text).read();
    }

    static String word(Token t) {
        return t.type() == TokenType.QUOTED_IDENTIFIER || t.type() == TokenType.STRING
                ? t.text() : t.text().toUpperCase(Locale.ROOT);
    }

    private static final class Broken extends RuntimeException {
        private static final long serialVersionUID = 1L;
        final int offset;

        Broken(String reason, int offset) {
            super(reason, null, false, false);
            this.offset = offset;
        }
    }

    private static final class Reader {
        private final String text;
        private final List<Token> tokens = new ArrayList<>();
        private final List<CodeUnit> units = new ArrayList<>();
        private final List<Failure> failures = new ArrayList<>();
        private String current = "";
        private int at;

        Reader(String text) {
            this.text = text;
        }

        Parsed read() {
            for (Token t : new SqlLexer(SqlFlavor.ORACLE).tokenize(text)) {
                String s = t.text();
                if (t.type() == TokenType.COMMENT && s.startsWith("/*") && !s.endsWith("*/")
                        || t.type() == TokenType.STRING && (s.length() < 2 || !s.endsWith("'"))) {
                    failures.add(new Failure("", t.start(), "unterminated"));
                }
                if (t.significant()) {
                    tokens.add(t);
                }
            }
            while (at < tokens.size()) {
                int from = at;
                current = "";
                try {
                    unit();
                } catch (Broken b) {
                    failures.add(new Failure(current, b.offset, b.getMessage()));
                    // Si riparte dalla prossima barra o dal prossimo CREATE.
                    at = Math.max(at, from + 1);
                    while (at < tokens.size() && !is(at, "CREATE")
                            && tokens.get(at).type() != TokenType.SLASH_TERMINATOR) {
                        at++;
                    }
                }
                if (at == from) {
                    at++;
                }
            }
            return new Parsed(units, failures);
        }

        private boolean is(int i, String word) {
            return i >= 0 && i < tokens.size() && word(tokens.get(i)).equals(word);
        }

        private boolean is(String word) {
            return is(at, word);
        }

        private Token peek() {
            if (at >= tokens.size()) {
                throw new Broken("unterminated", tokens.getLast().start());
            }
            return tokens.get(at);
        }

        private Token next() {
            Token t = peek();
            at++;
            return t;
        }

        private void unit() {
            int start = at;
            boolean created = is("CREATE");
            if (created) {
                at++;
                while (is("OR") || is("REPLACE") || is("EDITIONABLE") || is("NONEDITIONABLE")) {
                    at++;
                }
            }
            if (at >= tokens.size()) {
                return;
            }
            String kind = word(tokens.get(at));
            switch (kind) {
                case "PROCEDURE", "FUNCTION" -> {
                    at++;
                    routine(name(), kind, start);
                }
                case "PACKAGE", "TYPE" -> {
                    at++;
                    boolean body = is("BODY");
                    if (kind.equals("TYPE") && !body) {
                        skipStatement();
                        return;
                    }
                    at += body ? 1 : 0;
                    container(name(), start);
                }
                case "TRIGGER" -> {
                    at++;
                    trigger(name(), start);
                }
                case "DECLARE", "BEGIN" -> {
                    PlsqlUnit u = unit("anonymous", "BLOCK", start);
                    current = u.name;
                    if (kind.equals("DECLARE")) {
                        take(u);
                        declarations(u);
                    } else {
                        block(u);
                    }
                    finish(u);
                }
                default -> skipStatement();
            }
        }

        private void skipStatement() {
            while (at < tokens.size()) {
                Token t = tokens.get(at++);
                if (t.type() == TokenType.SEMICOLON || t.type() == TokenType.SLASH_TERMINATOR) {
                    return;
                }
            }
        }

        /** Il nome, anche con lo schema. */
        private String name() {
            String n = next().text();
            while (is(".")) {
                at++;
                n = n + "." + next().text();
            }
            return n.replace("\"", "");
        }

        private static PlsqlUnit unit(String name, String kind, int start) {
            PlsqlUnit u = new PlsqlUnit();
            u.name = name;
            u.kind = kind;
            u.start = start;
            return u;
        }

        private Token take(PlsqlUnit u) {
            Token t = next();
            u.code.add(t);
            return t;
        }

        private void finish(PlsqlUnit u) {
            int first = u.start;
            u.all = List.copyOf(tokens.subList(first, at));
            u.start = tokens.get(first).start();
            u.end = tokens.get(at - 1).end();
            Set<Integer> lines = new java.util.HashSet<>();
            int line = 0;
            int counted = u.start;
            for (Token t : u.all) {
                for (; counted < t.start(); counted++) {
                    if (text.charAt(counted) == '\n') {
                        line++;
                    }
                }
                lines.add(line);
            }
            u.metrics = new CodeUnit.Metrics(lines.size(), u.metrics.complexity(), u.metrics.depth());
            units.add(u);
        }

        private void routine(String name, String kind, int start) {
            PlsqlUnit u = unit(name, kind, start);
            current = name;
            u.code.addAll(tokens.subList(start, at));
            int parens = 0;
            while (true) {
                Token t = take(u);
                String w = word(t);
                if (w.equals("(")) {
                    parens++;
                }
                if (w.equals(")")) {
                    parens--;
                }
                if (parens == 1 && (w.equals("(") || w.equals(",")) && at < tokens.size()) {
                    Token p = peek();
                    u.parameters.add(new PlsqlUnit.Decl(p.text(), "", null, p.start()));
                }
                if (parens == 0 && (w.equals(";") || w.equals("/"))) {
                    return; // solo la dichiarazione
                }
                if (parens == 0 && (w.equals("IS") || w.equals("AS"))) {
                    break;
                }
            }
            if (is("LANGUAGE") || is("EXTERNAL")) {
                skipStatement();
                return;
            }
            declarations(u);
            finish(u);
        }

        /** Le dichiarazioni fino al BEGIN, poi il corpo. */
        private void declarations(PlsqlUnit u) {
            while (true) {
                String w = word(peek());
                if (w.equals("BEGIN")) {
                    block(u);
                    return;
                }
                if (w.equals("PROCEDURE") || w.equals("FUNCTION")) {
                    int start = at++;
                    String outer = current;
                    routine(outer + "." + name(), w, start);
                    current = outer;
                } else {
                    declaration(u);
                }
            }
        }

        private void declaration(PlsqlUnit u) {
            int from = at;
            int parens = 0;
            while (true) {
                Token t = take(u);
                if (t.text().equals("(")) {
                    parens++;
                } else if (t.text().equals(")")) {
                    parens--;
                } else if (parens == 0 && t.type() == TokenType.SEMICOLON) {
                    break;
                } else if (parens == 0 && word(t).equals("BEGIN")) {
                    throw new Broken("mismatched", t.start());
                }
            }
            Token first = tokens.get(from);
            if (Set.of("TYPE", "SUBTYPE", "CURSOR", "PRAGMA").contains(word(first)) || at - from < 3) {
                return;
            }
            int type = is(from + 1, "CONSTANT") ? from + 2 : from + 1;
            Token init = null;
            for (int i = type; i < at - 1; i++) {
                if (is(i, "DEFAULT")) {
                    init = tokens.get(i + 1);
                } else if (is(i, ":") && is(i + 1, "=")) {
                    init = tokens.get(i + 2);
                }
            }
            u.variables.add(new PlsqlUnit.Decl(first.text(), word(tokens.get(type)), init, first.start()));
        }

        /** Un corpo BEGIN … END, con i blocchi che contiene. */
        private void block(PlsqlUnit u) {
            if (u.body < 0) {
                u.body = u.code.size();
            }
            Deque<String> open = new ArrayDeque<>();
            int complexity = u.metrics.complexity();
            int depth = u.metrics.depth();
            boolean loopHeader = false;
            int sqlFrom = -1;
            do {
                Token t = take(u);
                String w = t.type() == TokenType.QUOTED_IDENTIFIER || t.type() == TokenType.STRING ? "" : word(t);
                if (sqlFrom < 0 && SQL_STARTS.contains(w) && SQL_AFTER.contains(word(tokens.get(at - 2)))) {
                    sqlFrom = t.start();
                }
                switch (w) {
                    case "BEGIN", "IF", "CASE" -> open.push(w);
                    case "DECLARE" -> {
                        // Il blocco interno conta nella stessa routine.
                        u.metrics = new CodeUnit.Metrics(0, complexity, depth);
                        declarations(u);
                        complexity = u.metrics.complexity();
                        depth = Math.max(u.metrics.depth(), depth);
                    }
                    case "FOR", "WHILE" -> loopHeader = true;
                    case "LOOP" -> {
                        open.push(w);
                        complexity += loopHeader ? 1 : 0;
                        loopHeader = false;
                    }
                    case "ELSIF" -> complexity++;
                    case "WHEN" -> complexity += is("MATCHED") || is("NOT") ? 0 : 1;
                    case ";" -> {
                        loopHeader = false;
                        if (sqlFrom >= 0) {
                            u.sql.add(new CodeUnit.Range(sqlFrom, t.end()));
                            sqlFrom = -1;
                        }
                    }
                    case "END" -> close(u, open, t);
                    default -> {
                        if (t.type() == TokenType.SLASH_TERMINATOR || w.equals("CREATE")) {
                            throw new Broken("unterminated", t.start());
                        }
                        if (w.startsWith("$IF")) {
                            throw new Broken("unsupported", t.start());
                        }
                    }
                }
                if (w.equals("IF")) {
                    complexity++;
                }
                depth = Math.max(depth, open.size());
            } while (!open.isEmpty());
            // Il nome dopo l'ultimo END e il punto e virgola.
            while (at < tokens.size() && tokens.get(at - 1).type() != TokenType.SEMICOLON
                    && tokens.get(at).type() != TokenType.SLASH_TERMINATOR) {
                take(u);
            }
            u.metrics = new CodeUnit.Metrics(0, complexity, depth);
        }

        private void close(PlsqlUnit u, Deque<String> open, Token end) {
            String top = open.pop();
            switch (top) {
                case "IF", "LOOP" -> {
                    if (!is(top)) {
                        throw new Broken("mismatched", end.start());
                    }
                    take(u);
                }
                case "CASE" -> {
                    if (is("CASE")) {
                        take(u);
                    }
                }
                default -> {
                    if (is("IF") || is("LOOP") || is("CASE")) {
                        throw new Broken("mismatched", end.start());
                    }
                }
            }
        }

        private void container(String name, int start) {
            current = name;
            while (!is("IS") && !is("AS")) {
                next();
            }
            at++;
            PlsqlUnit u = unit(name, "PACKAGE", start);
            while (true) {
                String w = word(peek());
                if (w.equals("END")) {
                    skipStatement();
                    return;
                }
                if (w.equals("BEGIN")) {
                    block(u);
                    finish(u);
                    return;
                }
                if (w.equals("MEMBER") || w.equals("STATIC") || w.equals("CONSTRUCTOR")
                        || w.equals("MAP") || w.equals("ORDER") || w.equals("OVERRIDING")) {
                    at++;
                } else if (w.equals("PROCEDURE") || w.equals("FUNCTION")) {
                    int from = at++;
                    routine(name + "." + name(), w, from);
                    current = name;
                } else {
                    // Variabili e tipi di package: pubblici o condivisi, non si giudicano inutilizzati.
                    declaration(u);
                }
            }
        }

        private void trigger(String name, int start) {
            current = name;
            while (!is("BEGIN") && !is("DECLARE")) {
                Token t = next();
                if (word(t).equals("COMPOUND")) {
                    throw new Broken("unsupported", t.start());
                }
                if (word(t).equals("CALL")) {
                    skipStatement();
                    return;
                }
            }
            PlsqlUnit u = unit(name, "TRIGGER", start);
            u.code.addAll(tokens.subList(start, at));
            if (is("DECLARE")) {
                take(u);
                declarations(u);
            } else {
                block(u);
            }
            finish(u);
        }
    }
}
