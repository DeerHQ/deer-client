#!/usr/bin/env bash
# Accende Orca su Xvfb, senza audio, e registra che cosa manderebbe alla voce
# per una finestra GTK di controllo e per Deer Client (docs/ACCESSIBILITA.md).
#
#   ./gradlew :app-desktop:installDist
#   scripts/a11y-orca.sh /tmp/orca      # la cartella riceve registri e immagini
#
# Vuole: orca at-spi2-core libatk-adaptor python3-pyatspi python3-gi
# gir1.2-gtk-3.0 speech-dispatcher openbox xdotool xvfb (e imagemagick per le
# immagini). PYTHON è quello per cui esiste python3-gi.
set -u
root=$(cd "$(dirname "$0")/.." && pwd)
out=$(mkdir -p "${1:?cartella dei risultati}" && cd "$1" && pwd)
PYTHON=${PYTHON:-/usr/bin/python3.12}
if [ -z "${DBUS_DEER:-}" ]; then
    export DBUS_DEER=1 HOME="$out/utente" XDG_RUNTIME_DIR="$out/runtime"
    mkdir -p "$HOME" "$XDG_RUNTIME_DIR" && chmod 700 "$XDG_RUNTIME_DIR"
    unset XDG_CONFIG_HOME XDG_DATA_HOME XDG_CACHE_HOME
    exec dbus-run-session -- "$0" "$out"
fi

pids=()
# Alla fine si fermano solo i processi avviati qui, e speech-dispatcher, che
# Orca avvia da sé e lascia il suo numero in XDG_RUNTIME_DIR.
pulizia() {
    pids+=($(cat "$XDG_RUNTIME_DIR/speech-dispatcher/pid" 2>/dev/null))
    kill "${pids[@]}" 2>/dev/null
    sleep 2
    kill -9 "${pids[@]}" 2>/dev/null
}
trap pulizia EXIT

# Voce muta: senza scheda audio il modulo di serie resta in attesa e Orca si
# ferma alla seconda frase. Questo «sintetizzatore» esegue solo `true`.
spd="$HOME/.config/speech-dispatcher"
mkdir -p "$spd/modules"
printf 'DefaultModule muto\nAddModule "muto" "sd_generic" "muto.conf"\n' >"$spd/speechd.conf"
printf 'GenericExecuteSynth "true"\nAddVoice "en" "MALE1" "en"\n' >"$spd/modules/muto.conf"

export DISPLAY=:${ORCA_DISPLAY:-77} LANG=C.UTF-8 GTK_MODULES=gail:atk-bridge
unset NO_AT_BRIDGE
Xvfb "$DISPLAY" -screen 0 1600x1000x24 >"$out/xvfb.log" 2>&1 & pids+=($!)
sleep 2
openbox >"$out/openbox.log" 2>&1 & pids+=($!)
/usr/libexec/at-spi-bus-launcher --launch-immediately >"$out/atspi.log" 2>&1 & pids+=($!)
sleep 2
for p in IsEnabled ScreenReaderEnabled; do
    gdbus call --session -d org.a11y.Bus -o /org/a11y/bus \
        -m org.freedesktop.DBus.Properties.Set org.a11y.Status "$p" '<true>' >/dev/null
done

cat >"$out/control.py" <<'PY'
import gi
gi.require_version("Gtk", "3.0")
from gi.repository import Gtk
w = Gtk.Window(title="finestra di controllo")
box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
for label in ("Primo pulsante di controllo", "Secondo pulsante di controllo"):
    box.add(Gtk.Button(label=label))
w.add(box)
w.connect("destroy", Gtk.main_quit)
w.show_all()
Gtk.main()
PY

debug="$out/orca-debug.log"
: >"$debug"
# Orca scrive il registro a blocchi: senza svuotarlo a ogni riga le frasi
# arrivano in ritardo, o si perdono alla chiusura.
"$PYTHON" -c 'import builtins, runpy, sys
real = builtins.open
def lines(f, mode="r", *a, **k):
    if f == sys.argv[1].split("=", 1)[1] and "w" in mode:
        a, k = (), {**k, "buffering": 1}
    return real(f, mode, *a, **k)
builtins.open = lines
sys.argv[0] = "/usr/bin/orca"
runpy.run_path("/usr/bin/orca", run_name="__main__")' \
    --debug-file="$debug" --replace >"$out/orca.out" 2>&1 & pids+=($!)
orca=$!
sleep 8

# passo <nome> [tasto]: preme il tasto e scrive le frasi mandate alla voce da lì in poi.
passo() {
    local name=$1 from
    from=$(wc -l <"$debug")
    case "${2:-}" in
        "") ;;
        clic) xdotool mousemove "${NAV_X:-275}" "${NAV_Y:-269}" click 1 ;;
        *) xdotool key --clearmodifiers "$2" ;;
    esac
    sleep "${3:-3}"
    echo "== $name"
    tail -n +"$((from + 1))" "$debug" | grep -a -o "SPEECH OUTPUT: .*" || echo "(niente)"
    command -v import >/dev/null && import -window root "$out/$(echo "$name" | tr -c 'A-Za-z0-9\n' '-').png"
}
{
    echo "== avvio di Orca"; grep -a -o "SPEECH OUTPUT: .*" "$debug" || echo "(niente)"
    "$PYTHON" "$out/control.py" >"$out/control.log" 2>&1 & pids+=($!)
    control=$!
    passo "controllo: apertura" "" 5
    passo "controllo: Tab" Tab
    passo "controllo: Tab ancora" Tab

    "$PYTHON" "$root/scripts/smoke-home.py" "$out/dati" >/dev/null
    from=$(wc -l <"$debug")
    DEER_CLIENT_HOME="$out/dati/home" "$root/app-desktop/build/install/deer-client/bin/deer-client" \
        >"$out/app.log" 2>&1 & pids+=($!)
    app=$!
    sleep 20
    echo "== Deer Client: avvio"
    tail -n +"$((from + 1))" "$debug" | grep -a -o "SPEECH OUTPUT: .*" || echo "(niente)"
    command -v import >/dev/null && import -window root "$out/client-avvio.png"
    echo "== finestra attiva: $(xdotool getactivewindow getwindowname)"
    passo "Deer Client: Tab 1" Tab
    passo "Deer Client: Tab 2" Tab
    passo "Deer Client: Tab 3" Tab
    passo "Deer Client: Maiusc+Tab" shift+Tab
    passo "Deer Client: F6 1" F6
    passo "Deer Client: F6 2" F6
    passo "Deer Client: F6 3" F6
    passo "Deer Client: F6 4" F6
    # Nel navigator: un clic sulla connessione di prova, poi le frecce.
    passo "Deer Client: clic sulla connessione" clic
    passo "Deer Client: Giu" Down
    passo "Deer Client: Su" Up
    passo "Deer Client: Destra" Right 5
    passo "Deer Client: Giu nel navigator" Down
    echo "== finestra attiva: $(xdotool getactivewindow getwindowname)"
    echo "== albero AT-SPI con Deer Client aperto"
    "$PYTHON" "$root/scripts/a11y-atspi-tree.py"
    kill "$app"; sleep 3
    passo "controllo: di nuovo, Tab" Tab
    kill "$control"
    kill -0 "$orca" 2>/dev/null && echo "== Orca ancora acceso" || echo "== Orca si è fermato"
} > >(tee "$out/frasi.txt") 2>&1
