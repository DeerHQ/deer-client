package deer.client.app.editor;

import deer.client.app.I18n;
import deer.client.app.sqleditor.VimEngine;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.HBox;
import org.fxmisc.richtext.CodeArea;

/**
 * La modalità Vim nell'editor: filtra i tasti del {@link CodeArea} e li passa
 * a {@link VimEngine}. Nel modo inserimento i tasti scrivono come sempre; le
 * combinazioni con Shortcut (eseguire, salvare...) passano sempre. Mostra il
 * modo e la riga dei comandi ({@code :} e {@code /}) nella barra sotto
 * l'editor.
 */
final class VimKeys {
    private final CodeArea code;
    private final VimEngine engine;
    private final Label mode = new Label();
    private final Label prompt = new Label();
    private final TextField line = new TextField();
    private final HBox commandBox = new HBox(2, prompt, line);
    private boolean enabled;
    private final VimEngine.Buffer buffer;

    /** Ciò che la modalità chiede all'editor. */
    interface Host {
        /** Salva lo script. */
        void save();

        /** Chiude la scheda. */
        void close();

        /**
         * Un messaggio nella barra.
         *
         * @param text il messaggio
         */
        void message(String text);
    }

    VimKeys(CodeArea code, Host host) {
        this.code = code;
        this.buffer = new VimEngine.Buffer() {
            @Override
            public String text() {
                return code.getText();
            }

            @Override
            public int caret() {
                return code.getCaretPosition();
            }

            @Override
            public void select(int anchor, int caret) {
                int len = code.getLength();
                code.selectRange(Math.clamp(anchor, 0, len), Math.clamp(caret, 0, len));
                code.requestFollowCaret();
            }

            @Override
            public void replace(int start, int end, String text) {
                code.replaceText(start, end, text);
            }

            @Override
            public void undo() {
                code.undo();
            }

            @Override
            public void redo() {
                code.redo();
            }
        };
        this.engine = new VimEngine(new VimEngine.Actions() {
            @Override
            public void save() {
                host.save();
            }

            @Override
            public void close() {
                host.close();
            }

            @Override
            public void commandLine(char p) {
                openCommandLine(p);
            }

            @Override
            public void message(String message) {
                host.message(message);
            }
        });
        mode.getStyleClass().add("vim-mode");
        line.getStyleClass().add("vim-command");
        deer.client.app.ui.A11y.name(line, I18n.t("access.vimCommand"));
        line.setPrefColumnCount(24);
        commandBox.getStyleClass().add("vim-command-box");
        commandBox.setVisible(false);
        commandBox.setManaged(false);
        mode.setVisible(false);
        mode.setManaged(false);
        line.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.ENTER) {
                char p = prompt.getText().isEmpty() ? ':' : prompt.getText().charAt(0);
                String text = line.getText();
                closeCommandLine();
                engine.command(p, text, buffer);
                refresh();
                e.consume();
            } else if (e.getCode() == KeyCode.ESCAPE) {
                closeCommandLine();
                e.consume();
            }
        });
        code.addEventFilter(KeyEvent.KEY_PRESSED, this::pressed);
        code.addEventFilter(KeyEvent.KEY_TYPED, this::typed);
    }

    /** @return l'indicatore del modo, per la barra */
    Label modeLabel() {
        return mode;
    }

    /** @return la riga dei comandi, per la barra */
    HBox commandLine() {
        return commandBox;
    }

    /** @return il motore, per le prove */
    VimEngine engine() {
        return engine;
    }

    /** @return vero se la modalità Vim è accesa */
    boolean enabled() {
        return enabled;
    }

    /**
     * Accende o spegne la modalità; accesa comincia nel modo normale.
     *
     * @param on vero per accenderla
     */
    void setEnabled(boolean on) {
        if (on == enabled) {
            return;
        }
        enabled = on;
        if (on) {
            engine.escape(buffer);
        }
        mode.setVisible(on);
        mode.setManaged(on);
        if (!on) {
            closeCommandLine();
        }
        refresh();
    }

    private void pressed(KeyEvent e) {
        if (!enabled) {
            return;
        }
        KeyCode k = e.getCode();
        if (k == KeyCode.ESCAPE) {
            if (engine.mode() != VimEngine.Mode.NORMAL || !engine.pending().isEmpty()) {
                engine.key("<Esc>", buffer);
                refresh();
                e.consume();
            }
            return;
        }
        if (engine.mode() == VimEngine.Mode.INSERT) {
            return;
        }
        if (k == KeyCode.R && e.isControlDown() && !e.isMetaDown()) {
            engine.key("<C-r>", buffer);
            refresh();
            e.consume();
            return;
        }
        if (e.isShortcutDown() || e.isAltDown()) {
            return;
        }
        String key = switch (k) {
            case ENTER -> "<CR>";
            case BACK_SPACE -> "<BS>";
            case DELETE -> "x";
            case TAB -> "";
            default -> null;
        };
        if (key != null) {
            if (!key.isEmpty()) {
                engine.key(key, buffer);
                refresh();
            }
            e.consume();
        }
    }

    private void typed(KeyEvent e) {
        if (!enabled || engine.mode() == VimEngine.Mode.INSERT || e.isShortcutDown() || e.isControlDown()) {
            return;
        }
        String ch = e.getCharacter();
        if (!ch.isEmpty() && ch.charAt(0) >= 0x20 && ch.charAt(0) != 0x7f) {
            engine.key(ch, buffer);
            refresh();
        }
        e.consume();
    }

    /**
     * Un tasto dato da fuori, come se si fosse premuto: serve alle prove.
     *
     * @param key il tasto, nella forma di {@link VimEngine#key}
     */
    void press(String key) {
        if (!enabled) {
            return;
        }
        if (!engine.key(key, buffer)) {
            code.replaceSelection(key);
        }
        refresh();
    }

    private void openCommandLine(char p) {
        prompt.setText(String.valueOf(p));
        line.clear();
        commandBox.setVisible(true);
        commandBox.setManaged(true);
        line.requestFocus();
    }

    /**
     * Esegue un comando come se lo si fosse scritto nella riga dei comandi.
     *
     * @param p {@code :} o {@code /}
     * @param text il comando
     */
    void command(char p, String text) {
        engine.command(p, text, buffer);
        refresh();
    }

    private void closeCommandLine() {
        commandBox.setVisible(false);
        commandBox.setManaged(false);
        if (enabled) {
            code.requestFocus();
        }
    }

    private void refresh() {
        code.getStyleClass().removeAll("vim-normal", "vim-visual");
        if (!enabled) {
            mode.setText("");
            return;
        }
        String text = switch (engine.mode()) {
            case NORMAL -> I18n.t("writing.vim.normal");
            case INSERT -> I18n.t("writing.vim.insert");
            case VISUAL -> I18n.t("writing.vim.visual");
        };
        String pending = engine.pending();
        mode.setText(pending.isEmpty() ? text : text + "  " + pending);
        if (engine.mode() == VimEngine.Mode.NORMAL) {
            code.getStyleClass().add("vim-normal");
        } else if (engine.mode() == VimEngine.Mode.VISUAL) {
            code.getStyleClass().add("vim-visual");
        }
    }
}
