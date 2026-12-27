package deer.client.app.help;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Il manuale dentro l'app: {@code docs/MANUALE.md}, copiato nelle risorse
 * dalla build ({@code helpResources} in {@code app-desktop/build.gradle.kts}),
 * diviso in sezioni ai titoli di livello 2 e 3. Il primo blocco, prima del
 * primo capitolo, è la pagina iniziale.
 *
 * <p>Un manuale in un'altra lingua si chiama {@code MANUALE_<lingua>.md}
 * accanto all'italiano, e prima di ogni titolo dichiara l'ancora del titolo
 * italiano con una riga {@code <a id="ancora"></a>}. L'italiano resta il
 * riferimento: ordine, livelli e ancore delle sezioni sono i suoi, e una
 * sezione che la traduzione non ha si mostra in italiano
 * ({@link #untranslated(Section)}). Se la traduzione non c'è affatto si usa
 * l'italiano per tutto e {@link #fallback()} è vero.
 */
public final class Manual {
    /** La cartella delle risorse dell'aiuto. */
    public static final String RESOURCES = "/deer/client/app/help/";

    private final String language;
    private final boolean fallback;
    private final List<Section> sections;
    /** Per ogni sezione il titolo italiano: gli argomenti dell'aiuto si cercano con quello. */
    private final List<String> italianTitles;
    /** Gli indici delle sezioni rimaste in italiano in un manuale tradotto. */
    private final Set<Integer> untranslated;

    /**
     * Una sezione: un capitolo (livello 2) o un paragrafo di capitolo (livello 3).
     *
     * @param index la posizione nel manuale, da 0
     * @param level 1 per la pagina iniziale, 2 o 3
     * @param chapter l'indice della sezione di livello 2 che la contiene (sé stessa per un capitolo)
     * @param blocks i blocchi, a cominciare dal titolo
     * @param text il testo senza Markdown, per la ricerca
     */
    public record Section(int index, int level, String title, String slug, int chapter, List<Markdown.Block> blocks,
            String text) {}

    /** Un risultato della ricerca: la sezione, un estratto e il punteggio. */
    public record Hit(Section section, String snippet, int score) {}

    Manual(String language, boolean fallback, String source) {
        this(language, fallback, source, null);
    }

    /**
     * @param italian il manuale italiano, che dà ordine, livelli e ancore
     * @param translated lo stesso manuale nella lingua data, o {@code null}
     */
    Manual(String language, boolean fallback, String italian, String translated) {
        this.language = language;
        this.fallback = fallback;
        List<Section> reference = split(Markdown.parse(italian));
        this.italianTitles = reference.stream().map(Section::title).toList();
        if (translated == null) {
            this.sections = reference;
            this.untranslated = Set.of();
            return;
        }
        Map<String, Section> own = new HashMap<>();
        for (Section s : split(Markdown.parse(translated))) {
            own.putIfAbsent(s.slug(), s);
        }
        List<Section> merged = new ArrayList<>();
        Set<Integer> missing = new HashSet<>();
        for (Section it : reference) {
            Section t = own.get(it.slug());
            if (t == null) {
                merged.add(it);
                missing.add(it.index());
            } else {
                merged.add(new Section(it.index(), it.level(), t.title(), it.slug(), it.chapter(), t.blocks(), t.text()));
            }
        }
        this.sections = List.copyOf(merged);
        this.untranslated = Set.copyOf(missing);
    }

    /**
     * Il manuale nella lingua data, con in italiano le sezioni che la
     * traduzione non ha; quello italiano se la traduzione non c'è.
     *
     * @param language il codice ISO della lingua dell'interfaccia
     */
    public static Manual load(String language) {
        String lang = language == null || language.isBlank() ? "it" : language;
        String it = read("MANUALE.md").orElseThrow(() -> new IllegalStateException(
                "Manuale assente dalle risorse: " + RESOURCES + "MANUALE.md"));
        if (!lang.equals("it") && lang.matches("[a-z]{2,3}")) {
            Optional<String> own = read("MANUALE_" + lang + ".md");
            if (own.isPresent()) {
                return new Manual(lang, false, it, own.get());
            }
        }
        return new Manual("it", !lang.equals("it"), it);
    }

    private static Optional<String> read(String name) {
        try (InputStream in = Manual.class.getResourceAsStream(RESOURCES + name)) {
            return in == null ? Optional.empty() : Optional.of(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static List<Section> split(List<Markdown.Block> blocks) {
        List<Section> out = new ArrayList<>();
        List<Markdown.Block> current = new ArrayList<>();
        String title = "";
        String slug = "";
        int level = 1;
        int chapter = 0;
        for (Markdown.Block b : blocks) {
            if (b instanceof Markdown.Heading h && (h.level() == 2 || h.level() == 3)) {
                out.add(section(out.size(), level, title, slug, chapter, current));
                current = new ArrayList<>();
                level = h.level();
                title = Markdown.plain(h.text());
                slug = h.slug();
                if (level == 2) {
                    chapter = out.size();
                }
            } else if (b instanceof Markdown.Heading h && h.level() == 1 && out.isEmpty() && current.isEmpty()) {
                title = Markdown.plain(h.text());
                slug = h.slug();
            }
            current.add(b);
        }
        out.add(section(out.size(), level, title, slug, chapter, current));
        return List.copyOf(out);
    }

    private static Section section(int index, int level, String title, String slug, int chapter,
            List<Markdown.Block> blocks) {
        StringBuilder text = new StringBuilder();
        for (Markdown.Block b : blocks) {
            text.append(Markdown.plain(b)).append('\n');
        }
        return new Section(index, level, title, slug, level == 1 ? index : chapter, List.copyOf(blocks),
                text.toString());
    }

    /** La lingua del testo. */
    public String language() {
        return language;
    }

    /** Vero se il manuale nella lingua chiesta non c'è e si mostra l'italiano. */
    public boolean fallback() {
        return fallback;
    }

    /** Vero se la sezione, in un manuale tradotto, è rimasta in italiano. */
    public boolean untranslated(Section s) {
        return untranslated.contains(s.index());
    }

    /** Tutte le sezioni, in ordine; la prima è la pagina iniziale. */
    public List<Section> sections() {
        return sections;
    }

    /** La pagina iniziale. */
    public Section home() {
        return sections.getFirst();
    }

    /** Le sezioni di un capitolo: il capitolo stesso e i suoi paragrafi. */
    public List<Section> chapter(Section s) {
        int start = s.chapter();
        List<Section> out = new ArrayList<>();
        for (int i = start; i < sections.size(); i++) {
            Section x = sections.get(i);
            if (i > start && x.level() <= 2) {
                break;
            }
            out.add(x);
            if (x.level() == 1) {
                break;
            }
        }
        return out;
    }

    /** La sezione col titolo dato, senza badare a maiuscole e accenti. */
    public Optional<Section> byTitle(String title) {
        String wanted = Markdown.fold(title).strip();
        return sections.stream().filter(s -> Markdown.fold(s.title()).strip().equals(wanted)).findFirst();
    }

    /** La sezione con l'ancora data (quella di GitHub, senza «#»). */
    public Optional<Section> bySlug(String slug) {
        String s = slug.startsWith("#") ? slug.substring(1) : slug;
        return sections.stream().filter(x -> x.slug().equals(s)).findFirst();
    }

    /**
     * La sezione di un argomento, cercata col titolo italiano anche in un
     * manuale tradotto; la pagina iniziale se il titolo non c'è.
     */
    public Section of(HelpTopic topic) {
        String wanted = Markdown.fold(topic.heading()).strip();
        for (int i = 0; i < italianTitles.size(); i++) {
            if (Markdown.fold(italianTitles.get(i)).strip().equals(wanted)) {
                return sections.get(i);
            }
        }
        return home();
    }

    /**
     * Cerca le parole nel manuale. Una sezione risponde se contiene tutte le
     * parole (anche come parte di una parola, senza badare ad accenti e
     * maiuscole); le parole nel titolo contano di più. Al massimo 50 risultati.
     */
    public List<Hit> search(String query) {
        String[] words = Arrays.stream(Markdown.fold(query).split("[\\s,;]+")).filter(w -> !w.isBlank())
                .map(Manual::stem).toArray(String[]::new);
        if (words.length == 0) {
            return List.of();
        }
        List<Hit> hits = new ArrayList<>();
        for (Section s : sections) {
            String title = Markdown.fold(s.title());
            String body = Markdown.fold(s.text());
            int score = 0;
            boolean all = true;
            for (String w : words) {
                int inTitle = count(title, w);
                int inBody = count(body, w);
                if (inTitle + inBody == 0) {
                    all = false;
                    break;
                }
                score += inTitle * 20 + Math.min(inBody, 10);
            }
            if (all) {
                hits.add(new Hit(s, snippet(s.text(), body, words[0]), score));
            }
        }
        hits.sort(Comparator.comparingInt(Hit::score).reversed().thenComparingInt(h -> h.section().index()));
        return List.copyOf(hits.subList(0, Math.min(50, hits.size())));
    }

    /**
     * La radice di una parola lunga, senza le vocali finali: «confronto»
     * trova anche «confrontare» e «connessione» anche «connessioni».
     */
    static String stem(String word) {
        if (word.length() < 5) {
            return word;
        }
        int end = word.length();
        while (end > 4 && "aeiou".indexOf(word.charAt(end - 1)) >= 0) {
            end--;
        }
        return word.substring(0, end);
    }

    private static int count(String text, String word) {
        int n = 0;
        for (int i = text.indexOf(word); i >= 0; i = text.indexOf(word, i + word.length())) {
            n++;
        }
        return n;
    }

    /** Un estratto attorno alla prima parola trovata nel testo, su una riga. */
    static String snippet(String text, String folded, String word) {
        int at = folded.length() == text.length() ? folded.indexOf(word) : -1;
        // Il titolo è la prima riga: l'estratto preferisce il corpo.
        int firstLine = text.indexOf('\n');
        if (firstLine > 0 && at >= 0 && at < firstLine) {
            int again = folded.indexOf(word, firstLine);
            at = again >= 0 ? again : firstLine + 1;
        } else if (at < 0) {
            at = Math.max(0, firstLine + 1);
        }
        int start = Math.max(firstLine + 1, at - 50);
        int end = Math.min(text.length(), at + 90);
        if (start >= end) {
            return "";
        }
        String s = text.substring(start, end).replaceAll("\\s+", " ").strip();
        return (start > firstLine + 1 ? "…" : "") + s + (end < text.length() ? "…" : "");
    }
}
