#!/usr/bin/env bash
# Scarica Temurin dal suo rilascio su GitHub: sempre la stessa versione, e solo se
# è il file che conosciamo.
#
#   temurin.sh [architettura]
#
# Le impronte SHA-256 stanno qui e non si leggono dal rilascio: chi potesse cambiare
# un archivio cambierebbe anche l'impronta che gli sta accanto. Come si passa a una
# versione nuova è in BUILD.md, «La CI».
#
# Scrive in GITHUB_OUTPUT dove sta l'archivio.
set -euo pipefail

version=25.0.5.1+2
arch="${1:-}"

case "$RUNNER_OS" in
  Linux) system=linux; kind=tar.gz ;;
  macOS) system=mac; kind=tar.gz ;;
  Windows) system=windows; kind=zip ;;
  *) echo "::error::Sistema sconosciuto: $RUNNER_OS"; exit 1 ;;
esac
case "${arch:-$RUNNER_ARCH}" in
  X64 | x64) arch=x64 ;;
  ARM64 | arm64 | aarch64) arch=aarch64 ;;
  *) echo "::error::Architettura sconosciuta: ${arch:-$RUNNER_ARCH}"; exit 1 ;;
esac
case "${arch}_$system" in
  x64_linux) digest=760f91b22c3efc9bd1b64ff950598231be82928cc807e30691a0e7a2995a62c0 ;;
  aarch64_linux) digest=c37879e0d08eeb1baa69fcbb7758cd455b7b1c0ceab1e2a136ccb1713c530984 ;;
  x64_mac) digest=b4b96fb7b9babd1b4faab1238e1835d0d7dd77b0690d220643c749a9ac00db36 ;;
  aarch64_mac) digest=248353ea41be39d5d2c1c67c7ce0ae4d1668966aacd0c5308464bc1be42f677b ;;
  x64_windows) digest=849d380ab0a64d9098e7d3a2de28beb73841c3b255c8284f019ccd8748c5eb5b ;;
  *) echo "::error::Nessuna impronta di Temurin $version per $arch su $system"; exit 1 ;;
esac

name="OpenJDK${version%%.*}U-jdk_${arch}_${system}_hotspot_${version//+/_}.$kind"
cd "$RUNNER_TEMP"
if command -v sha256sum > /dev/null; then check=(sha256sum); else check=(shasum -a 256); fi
verify() {
  echo "$digest  $name" | "${check[@]}" -c -
}

# Controlla la copia che userà setup-java, anche quando il volume resta tra job.
if [ -n "${JDK_CACHE:-}" ] && [ -f "$JDK_CACHE/$name" ]; then
  if cp "$JDK_CACHE/$name" "$name" && verify; then
    echo "Temurin $version dalla cache del runner."
    echo "file=$RUNNER_TEMP/$name" >> "$GITHUB_OUTPUT"
    exit 0
  fi
  echo "Archivio locale inutilizzabile, lo scarico di nuovo."
  rm -f "$name"
fi

curl -fsSL --connect-timeout 20 --retry 5 --retry-delay 10 --retry-all-errors -o "$name" \
  "https://github.com/adoptium/temurin${version%%.*}-binaries/releases/download/jdk-${version//+/%2B}/$name"
if ! verify; then
  echo "::error title=Java::$name non è il file che conosciamo: non si usa. Vedi BUILD.md, «La CI»."
  rm -f "$name"
  exit 1
fi
echo "Temurin $version dal rilascio su GitHub."
if [ -n "${JDK_CACHE:-}" ]; then
  # Pubblica il file intero o lascia intatta la copia precedente.
  if temp=$(mktemp "$JDK_CACHE/temurin.XXXXXXXX") && cp "$name" "$temp" && mv -f "$temp" "$JDK_CACHE/$name"; then
    echo "Archivio di Temurin salvato sul runner."
  else
    echo "::warning::Non ho potuto salvare Temurin nella cache del runner."
    rm -f "$temp"
  fi
fi
echo "file=$RUNNER_TEMP/$name" >> "$GITHUB_OUTPUT"
