#!/usr/bin/env bash
# Prova vera dei repository di scripts/repo_linux.py: li crea con una chiave
# usa e getta, li serve su 127.0.0.1 e installa Deer Client da lì con apt e
# con dnf, in container nuovi. Prima controlla che indice manomesso o scaduto,
# chiave sbagliata e pacchetto alterato o non firmato siano rifiutati.
#
#   scripts/repo-linux-e2e.sh [cartella con il .deb e il .rpm]
#
# Senza argomento usa app-desktop/build/package/installer, riempita da
#   ./gradlew :app-desktop:jpackageInstaller
#   ./gradlew :app-desktop:jpackageInstaller -PinstallerType=rpm
# Serve docker, e sulla macchina gli strumenti di repo_linux.py, rpmbuild,
# rpm2cpio, cpio e python3. Su Ubuntu 24.04:
#   apt install gnupg apt-utils rpm createrepo-c cpio
#
# La chiave e la passphrase nascono a ogni corsa in una cartella temporanea,
# che alla fine si cancella: non si stampano e non passano negli argomenti.
#
# Nelle prove di dnf sul repository le dipendenze del .rpm (xdg-utils e le
# librerie, per soname) sono un pacchetto finto fatto qui, con un
# xdg-desktop-menu che non fa niente: non dipendono dagli specchi delle
# distribuzioni, riguardano il nostro repository e non dicono nulla sulla voce
# di menu. Poi, in un container nuovo, dnf installa Deer Client con le
# dipendenze vere della distribuzione e ldd controlla che le librerie di
# JavaFX e del runtime si trovino tutte. Senza gli specchi,
# DEER_DNF_REAL_DEPS=0 salta questo passo. apt prende sempre le dipendenze
# vere dall'archivio di Ubuntu.
# I pacchetti vanno costruiti con lo stesso JDK di un rilascio (Temurin): il
# runtime dell'OpenJDK di Ubuntu 24.04 non parte su AlmaLinux 9 (glibc 2.38).
# Le immagini si possono cambiare con DEER_APT_IMAGE e DEER_DNF_IMAGES (per
# esempio con quelle di uno specchio).
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
packages="$(cd "${1:-$root/app-desktop/build/package/installer}" && pwd)"
apt_image="${DEER_APT_IMAGE:-ubuntu:24.04}"
dnf_images="${DEER_DNF_IMAGES:-fedora:43 almalinux:9}"
dnf_real_deps="${DEER_DNF_REAL_DEPS:-1}"

for tool in docker gpg rpmbuild rpm2cpio cpio python3; do
  command -v "$tool" >/dev/null || { echo "manca $tool" >&2; exit 1; }
done
ls "$packages"/*.deb "$packages"/*.rpm >/dev/null

work="$(mktemp -d)"
chmod 700 "$work"
server=""
cleanup() {
  [ -n "$server" ] && kill "$server" 2>/dev/null || true
  for home in "$work"/gpg-*; do
    [ -d "$home" ] && gpgconf --homedir "$home" --kill all 2>/dev/null || true
  done
  rm -rf "$work"
}
trap cleanup EXIT

step() { printf '\n== %s\n' "$*"; }

# Una chiave usa e getta in una GNUPGHOME sua, come la consiglia BUILD.md: la
# primaria certifica soltanto, firma una sottochiave, ed è la sola esportata.
# La passphrase va a gpg da stdin.
new_key() { # nome
  local home="$work/gpg-$1" fingerprint
  mkdir -m 700 "$home"
  head -c 24 /dev/urandom | base64 > "$work/$1.pass"
  local gpg=(gpg --homedir "$home" --batch --pinentry-mode loopback --passphrase-fd 0)
  "${gpg[@]}" --quick-gen-key "Prova $1 <prova@example.invalid>" rsa4096 cert never < "$work/$1.pass" 2>/dev/null
  fingerprint="$(gpg --homedir "$home" --batch --with-colons --list-keys | awk -F: '$1 == "fpr" { print $10; exit }')"
  "${gpg[@]}" --quick-add-key "$fingerprint" rsa4096 sign never < "$work/$1.pass" 2>/dev/null
  "${gpg[@]}" --armor --export-secret-subkeys < "$work/$1.pass" > "$work/$1.key"
  gpg --homedir "$home" --batch --armor --export > "$work/$1.asc"
}

# gpg con la chiave di prova, per rifirmare le copie manomesse di proposito.
resign() { # file destinazione
  gpg --homedir "$work/gpg-buona" --batch --yes --pinentry-mode loopback --passphrase-fd 0 \
    --armor --output "$2" --detach-sign "$1" < "$work/buona.pass"
}

step "chiavi usa e getta"
new_key buona
new_key altra

port="$(python3 -I -c 'import socket; s = socket.socket(); s.bind(("127.0.0.1", 0)); print(s.getsockname()[1])')"
base="http://127.0.0.1:$port"
www="$work/www"
mkdir "$www"

step "repository"
DEER_CLIENT_REPO_KEY_PASSPHRASE="$(cat "$work/buona.pass")" python3 -I "$root/scripts/repo_linux.py" \
  --packages "$packages" --out "$www/buono" --key-file "$work/buona.key" --url "$base/buono" --valid-days 30
cp "$work/altra.asc" "$www/altra.asc"

# Le copie manomesse. Ognuna cambia una cosa sola.
variant() { cp -a "$www/buono" "$www/$1"; sed -i "s#$base/buono#$base/$1#" "$www/$1"/deer-client.{sources,repo}; }

# apt: un indice cambiato dopo la firma.
variant indice
sed -i 's/^Version: .*/&.999/' "$www/indice/apt/dists/stable/main/binary-amd64/Packages"
gzip -9nc "$www/indice/apt/dists/stable/main/binary-amd64/Packages" \
  > "$www/indice/apt/dists/stable/main/binary-amd64/Packages.gz"
# apt: la firma dell'indice non è più la sua.
variant release
sed -i 's/^Origin: .*/Origin: Altri/' "$www/release/apt/dists/stable/InRelease" "$www/release/apt/dists/stable/Release"
# apt: un indice vecchio con la firma buona, come lo ripresenterebbe chi vuole
# tenere gli utenti a una versione superata. Lo ferma Valid-Until (--valid-days).
variant scaduto
dists="$www/scaduto/apt/dists/stable"
sed -i 's/^Valid-Until: .*/Valid-Until: Thu, 01 Jan 2026 00:00:00 +0000/' "$dists/Release"
gpg --homedir "$work/gpg-buona" --batch --yes --pinentry-mode loopback --passphrase-fd 0 \
  --armor --output "$dists/InRelease" --clearsign "$dists/Release" < "$work/buona.pass"
# apt e dnf: il pacchetto cambiato dopo l'indice, con la stessa dimensione.
variant pacchetto
for file in "$www"/pacchetto/apt/pool/main/*/*/*.deb "$www"/pacchetto/rpm/*/*.rpm; do
  python3 -I - "$file" <<'PY'
import os, sys
with open(sys.argv[1], "r+b") as f:
    f.seek(os.path.getsize(sys.argv[1]) // 2)
    byte = f.read(1)
    f.seek(-1, 1)
    f.write(bytes([byte[0] ^ 1]))
PY
done
# dnf: i metadati cambiati dopo la firma.
variant metadati
for file in "$www"/metadati/rpm/*/repodata/repomd.xml; do
  sed -i 's/<revision>[0-9]*</<revision>1</' "$file"
done
# dnf: un pacchetto non firmato in un indice firmato con la chiave giusta.
variant nonfirmato
for directory in "$www"/nonfirmato/rpm/*; do
  arch="$(basename "$directory")"
  for original in "$packages"/*.rpm; do
    [ "$(rpm -qp --qf '%{ARCH}' "$original")" = "$arch" ] || continue
    cp "$original" "$directory/$(rpm -qp --qf '%{NAME}-%{VERSION}-%{RELEASE}.%{ARCH}.rpm' "$original")"
  done
  rm -rf "$directory/repodata"
  createrepo_c --quiet --no-database --general-compress-type gz "$directory"
  resign "$directory/repodata/repomd.xml" "$directory/repodata/repomd.xml.asc"
done

# Le dipendenze del .rpm, finte: il nome xdg-utils, DejaVu Sans e i soname che il
# pacchetto chiede davvero. Se le librerie non ci fossero più, la prova si ferma.
rpm -qp --requires "$packages"/*.rpm | grep -F '()(64bit)' | sort -u > "$work/soname"
grep -qxF 'libgtk-3.so.0()(64bit)' "$work/soname" || { echo "il .rpm non chiede GTK 3" >&2; exit 1; }
{
  cat <<'SPEC'
Name: xdg-utils
Version: 99
Release: 1
Summary: Finto, solo per la prova del repository
License: none
BuildArch: noarch
SPEC
  sed 's/^/Provides: /' "$work/soname"
  echo 'Provides: font(dejavusans)'
  cat <<'SPEC'
%description
Finto.
%install
mkdir -p %{buildroot}/usr/bin
printf '#!/bin/sh\nexit 0\n' > %{buildroot}/usr/bin/xdg-desktop-menu
chmod 755 %{buildroot}/usr/bin/xdg-desktop-menu
%files
/usr/bin/xdg-desktop-menu
SPEC
} > "$work/xdg.spec"
rpmbuild --quiet --define "_topdir $work/rpmbuild" --define "_rpmdir $www/finti" -bb "$work/xdg.spec"
createrepo_c --quiet --no-database --general-compress-type gz "$www/finti"

# Le librerie native di JavaFX stanno in un jar dentro il pacchetto: si
# estraggono qui, per passarle a ldd nel container.
if [ "$dnf_real_deps" != 0 ]; then
  for original in "$packages"/*.rpm; do
    arch="$(rpm -qp --qf '%{ARCH}' "$original")"
    mkdir -p "$work/contenuto-$arch" "$www/javafx/$arch"
    (cd "$work/contenuto-$arch" && rpm2cpio "$original" | cpio -idm --quiet '*/javafx-graphics-*-linux*.jar')
    python3 -I - "$work/contenuto-$arch" "$www/javafx/$arch" <<'PY'
import pathlib, sys, zipfile
jar, = pathlib.Path(sys.argv[1]).rglob("javafx-graphics-*-linux*.jar")
with zipfile.ZipFile(jar) as content:
    content.extractall(sys.argv[2], [n for n in content.namelist() if n.endswith(".so")])
PY
  done
fi

python3 -I -m http.server "$port" --bind 127.0.0.1 --directory "$www" >"$work/http.log" 2>&1 &
server=$!
for _ in $(seq 50); do
  python3 -I -c "import urllib.request as u; u.build_opener(u.ProxyHandler({})).open('$base/buono/deer-client.asc')" 2>/dev/null && break
  sleep 0.2
done

# Nel container: la rete dell'host (per 127.0.0.1) e, se c'è, il suo proxy.
container() { # immagine script
  local image="$1" script="$2"
  docker run --rm -i --network host -v "$www:/www:ro" -e BASE="$base" \
    -e http_proxy -e https_proxy -e no_proxy="127.0.0.1,localhost" \
    "$image" bash -euo pipefail -c "$script"
}

step "apt su $apt_image"
container "$apt_image" '
export DEBIAN_FRONTEND=noninteractive
log=/tmp/apt.log
fail() { echo "FALLITA: $*"; tail -30 "$log"; exit 1; }
# Aggiunge il repository con i file che scrive lo strumento, come farà un utente.
use() { # variante [chiave]
  mkdir -p /etc/apt/keyrings
  cp "/www/${2:-$1/deer-client.asc}" /etc/apt/keyrings/deer-client.asc
  cp "/www/$1/deer-client.sources" /etc/apt/sources.list.d/deer-client.sources
  mkdir -p /tmp/ours
  cp "/www/$1/deer-client.sources" /tmp/ours/
  rm -rf /var/lib/apt/lists/*127.0.0.1* /var/cache/apt/*.bin /var/cache/apt/archives/*.deb
}
only_ours() { apt-get update -o Dir::Etc::sourcelist=/dev/null -o Dir::Etc::sourceparts=/tmp/ours \
  -o APT::Get::List-Cleanup=0 -o APT::Update::Error-Mode=any >"$log" 2>&1; }
refused() { # che cosa, errore atteso
  if only_ours; then fail "$1: apt-get update è riuscito"; fi
  grep -qE "$2" "$log" || fail "$1: rifiutato per un altro motivo"
  echo "rifiutato: $1 -> $(grep -E -m1 "$2" "$log")"
}

apt-get update -q >"$log" 2>&1 || fail "archivio di Ubuntu"

use buono altra.asc
refused "chiave sbagliata" "NO_PUBKEY|Missing key"
use indice
refused "indice Packages manomesso" "Hash Sum mismatch|unexpected size"
use release
refused "Release manomesso" "BADSIG|signatures were invalid|not signed"
use scaduto
refused "indice scaduto" "is expired"

use pacchetto
only_ours || fail "l update della variante con il pacchetto alterato"
if apt-get install -y --download-only deer-client >"$log" 2>&1; then fail "pacchetto alterato: scaricato"; fi
grep -q "Hash Sum mismatch" "$log" || fail "pacchetto alterato: rifiutato per un altro motivo"
echo "rifiutato: .deb alterato -> Hash Sum mismatch"

use buono
apt-get update -q -o APT::Update::Error-Mode=any >"$log" 2>&1 || fail "apt-get update"
if grep -E "^(W|E):" "$log"; then fail "avvisi di apt-get update"; fi
apt-get install -y deer-client >"$log" 2>&1 || fail "apt-get install"
apt-cache policy deer-client | grep -q "$BASE/buono/apt" || fail "il pacchetto non viene dal nostro repository"
/opt/deer-client/bin/deer-client --cli help >"$log" 2>&1 || fail "deer-client --cli help"
echo "installato con apt: deer-client $(dpkg-query -W -f "\${Version}" deer-client), deer-client --cli help risponde"
'

for image in $dnf_images; do
  step "dnf su $image"
  container "$image" '
log=/tmp/dnf.log
fail() { echo "FALLITA: $*"; tail -30 "$log"; exit 1; }
use() { # variante [chiave]
  cp "/www/$1/deer-client.repo" /etc/yum.repos.d/deer-client.repo
  if [ -n "${2:-}" ]; then sed -i "s#^gpgkey=.*#gpgkey=$BASE/$2#" /etc/yum.repos.d/deer-client.repo; fi
  printf "[finti]\nname=finti\nbaseurl=%s/finti\ngpgcheck=0\n" "$BASE" > /etc/yum.repos.d/finti.repo
}
# Ogni prova parte senza cache e senza chiavi già accettate.
ours() {
  rm -rf /var/cache/dnf /var/cache/libdnf5 /var/lib/dnf/repos /var/cache/yum
  for key in $(rpm -q gpg-pubkey --qf "%{NAME}-%{VERSION}-%{RELEASE} %{SUMMARY}\n" 2>/dev/null \
      | grep "Prova " | cut -d" " -f1); do rpm -e "$key"; done
  dnf -y --disablerepo="*" --enablerepo=deer-client --enablerepo=finti \
    --setopt=deer-client.skip_if_unavailable=False "$@" >"$log" 2>&1
}
refused() { # che cosa, errore atteso
  if ours install deer-client; then fail "$1: dnf install è riuscito"; fi
  grep -qiE "$2" "$log" || fail "$1: rifiutato per un altro motivo"
  if rpm -q deer-client >/dev/null; then fail "$1: deer-client risulta installato"; fi
  echo "rifiutato: $1 -> $(grep -iE -m1 "$2" "$log" | sed "s/^ *//")"
}

use buono altra.asc
refused "chiave sbagliata" "Failed to download metadata.*(Signing key not found|Bad GPG signature)"
use metadati
refused "repomd.xml manomesso" "Failed to download metadata.*(Bad PGP signature|Bad GPG signature)"
use pacchetto
refused "rpm alterato" "checksum doesn.t match"
use nonfirmato
refused "rpm non firmato" "(Package|package) .*not signed"

use buono
ours install deer-client || fail "dnf install"
rpm -q deer-client >/dev/null || fail "deer-client non installato"
rpm -q --qf "%{RSAHEADER:pgpsig}" deer-client | grep -q "Key ID" || fail "il pacchetto installato non è firmato"
/opt/deer-client/bin/deer-client --cli help >"$log" 2>&1 || fail "deer-client --cli help"
echo "installato con dnf: $(rpm -q deer-client), firma verificata, deer-client --cli help risponde"
'
  if [ "$dnf_real_deps" = 0 ]; then
    echo "saltata l installazione con le dipendenze vere (DEER_DNF_REAL_DEPS=0)"
    continue
  fi
  step "dnf su $image, dipendenze vere"
  container "$image" '
log=/tmp/dnf.log
fail() { echo "FALLITA: $*"; tail -30 "$log"; exit 1; }
cp /www/buono/deer-client.repo /etc/yum.repos.d/deer-client.repo
dnf -y install deer-client >"$log" 2>&1 || fail "dnf install con le dipendenze vere"
rpm -q --whatprovides "libgtk-3.so.0()(64bit)" >/dev/null || fail "GTK 3 non installato"
runtime=/opt/deer-client/lib/runtime/lib
export LD_LIBRARY_PATH="$runtime:$runtime/server"
: > /tmp/mancanti
for library in /www/javafx/"$(rpm -q --qf "%{ARCH}" deer-client)"/*.so "$runtime"/*.so; do
  ldd "$library" > /tmp/ldd 2>&1 || fail "ldd $library"
  { grep "not found" /tmp/ldd || true; } | sed "s|^|$library:|" >> /tmp/mancanti
done
if [ -s /tmp/mancanti ]; then cat /tmp/mancanti; fail "mancano librerie"; fi
echo "installato con le dipendenze vere: ldd trova tutte le librerie di JavaFX e del runtime"
'
done

step "tutto passato"
