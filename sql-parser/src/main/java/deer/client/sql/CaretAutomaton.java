package deer.client.sql;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.antlr.v4.runtime.Token;
import org.antlr.v4.runtime.atn.ATN;
import org.antlr.v4.runtime.atn.ATNState;
import org.antlr.v4.runtime.atn.AtomTransition;
import org.antlr.v4.runtime.atn.RangeTransition;
import org.antlr.v4.runtime.atn.RuleStopState;
import org.antlr.v4.runtime.atn.RuleTransition;
import org.antlr.v4.runtime.atn.SetTransition;
import org.antlr.v4.runtime.atn.Transition;
import org.antlr.v4.runtime.misc.IntervalSet;

/**
 * Che cosa accetta la grammatica al cursore. Percorre la rete di transizioni
 * (ATN) del parser con i token prima del cursore, seguendo in parallelo
 * tutte le strade possibili, e al cursore raccoglie i token attesi e le regole
 * «di nome» (tabella, colonna, alias...) in cui si può entrare.
 *
 * <p>Il parser, con il recupero dagli errori, non basta: decide le
 * alternative guardando avanti, e su un testo troncato al cursore segnala
 * l'errore all'inizio della decisione, non al cursore. Qui invece non si
 * sceglie: si tengono tutte le configurazioni vive. I predicati di
 * precedenza si ignorano, il che accetta qualche strada in più ma nessuna in meno.
 */
final class CaretAutomaton {
    /** Oltre questo numero di configurazioni si rinuncia: decide il chiamante. */
    private static final int LIMIT = 20_000;

    /** Una chiamata di regola ancora aperta: dove tornare, quale regola, da quale token è cominciata. */
    static final class Frame {
        final int returnState;
        final int ruleIndex;
        final int startToken;
        final Frame parent;
        private final int hash;

        Frame(int returnState, int ruleIndex, int startToken, Frame parent) {
            this.returnState = returnState;
            this.ruleIndex = ruleIndex;
            this.startToken = startToken;
            this.parent = parent;
            this.hash = 31 * (31 * (31 * returnState + ruleIndex) + startToken) + (parent == null ? 0 : parent.hash);
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof Frame f) || f.hash != hash) {
                return false;
            }
            Frame a = this;
            Frame b = f;
            while (a != null && b != null) {
                if (a == b) {
                    return true;
                }
                if (a.returnState != b.returnState || a.ruleIndex != b.ruleIndex || a.startToken != b.startToken) {
                    return false;
                }
                a = a.parent;
                b = b.parent;
            }
            return a == b;
        }

        @Override
        public int hashCode() {
            return hash;
        }
    }

    private record Config(ATNState state, Frame stack) {}

    /**
     * Una regola di nome in cui si può entrare al cursore.
     *
     * @param ruleIndex la regola
     * @param stack le chiamate aperte che la contengono, dalla più interna
     */
    record Candidate(int ruleIndex, Frame stack) {}

    /**
     * Ciò che la grammatica accetta al cursore.
     *
     * @param tokens i token attesi fuori dalle regole di nome
     * @param candidates le regole di nome in cui si può entrare
     * @param topLevel vero se al cursore si può essere fuori da ogni istruzione,
     *     nella regola iniziale: dopo un terminatore, comincia un'istruzione nuova
     */
    record Result(IntervalSet tokens, List<Candidate> candidates, boolean topLevel) {}

    private final ATN atn;
    private final Set<Integer> preferred;

    CaretAutomaton(ATN atn, Set<Integer> preferredRules) {
        this.atn = atn;
        this.preferred = Set.copyOf(preferredRules);
    }

    /**
     * Percorre la grammatica dalla regola iniziale con i token dati.
     *
     * @param startRule la regola iniziale
     * @param tokenTypes i tipi dei token prima del cursore
     * @return ciò che si accetta dopo l'ultimo token, o {@code null} se i token
     *     non sono un inizio valido o le strade sono troppe
     */
    Result run(int startRule, int[] tokenTypes) {
        List<Config> moved = List.of(new Config(atn.ruleToStartState[startRule], null));
        for (int i = 0; i < tokenTypes.length; i++) {
            Set<Config> current = closure(moved, i, null);
            if (current == null) {
                return null;
            }
            List<Config> next = new ArrayList<>();
            for (Config c : current) {
                for (int t = 0; t < c.state().getNumberOfTransitions(); t++) {
                    Transition tr = c.state().transition(t);
                    if (!tr.isEpsilon() && tr.matches(tokenTypes[i], Token.MIN_USER_TOKEN_TYPE, atn.maxTokenType)) {
                        next.add(new Config(tr.target, c.stack()));
                    }
                }
            }
            if (next.isEmpty()) {
                return null;
            }
            moved = next;
        }
        Collector collector = new Collector();
        if (closure(moved, tokenTypes.length, collector) == null) {
            return null;
        }
        return new Result(collector.tokens, List.copyOf(collector.candidates), collector.topLevel);
    }

    private static final class Collector {
        final IntervalSet tokens = new IntervalSet();
        final Set<Candidate> candidates = new LinkedHashSet<>();
        boolean topLevel;
    }

    /**
     * Le configurazioni raggiungibili senza consumare token. Al cursore
     * ({@code collector} non nullo) non si entra nelle regole di nome e si
     * raccolgono i token attesi.
     */
    private Set<Config> closure(Iterable<Config> start, int tokenIndex, Collector collector) {
        Set<Config> result = new LinkedHashSet<>();
        Set<Config> visited = new HashSet<>();
        Deque<Config> work = new ArrayDeque<>();
        start.forEach(work::push);
        while (!work.isEmpty()) {
            Config c = work.pop();
            if (!visited.add(c)) {
                continue;
            }
            if (visited.size() > LIMIT) {
                return null;
            }
            ATNState s = c.state();
            if (collector != null && c.stack() == null) {
                collector.topLevel = true;
            }
            if (s instanceof RuleStopState) {
                if (c.stack() != null) {
                    work.push(new Config(atn.states.get(c.stack().returnState), c.stack().parent));
                }
                continue;
            }
            for (int t = 0; t < s.getNumberOfTransitions(); t++) {
                Transition tr = s.transition(t);
                if (tr instanceof RuleTransition rt) {
                    int rule = rt.target.ruleIndex;
                    if (collector != null && preferred.contains(rule)) {
                        collector.candidates.add(new Candidate(rule, c.stack()));
                        continue;
                    }
                    work.push(new Config(rt.target,
                            new Frame(rt.followState.stateNumber, rule, tokenIndex, c.stack())));
                } else if (tr.isEpsilon()) {
                    work.push(new Config(tr.target, c.stack()));
                } else {
                    result.add(c);
                    if (collector != null && (tr instanceof AtomTransition || tr instanceof RangeTransition
                            || tr instanceof SetTransition && tr.getClass() == SetTransition.class)) {
                        collector.tokens.addAll(tr.label());
                    }
                }
            }
        }
        return result;
    }
}
