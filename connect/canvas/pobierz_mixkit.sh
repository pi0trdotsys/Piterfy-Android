#!/bin/bash
# Otwiera po kolei strony wybranych filmów Mixkit i czeka, aż klikniesz „Download”; gotowe pliki przenosi do jednego folderu.
# Użycie: bash connect/canvas/pobierz_mixkit.sh [folder docelowy]   (Enter = pomiń film, Ctrl+C = koniec)
set -u
FROM="${DOWNLOADS:-$HOME/Downloads}"
TO="${1:-$FROM/piterfy-klipy}"
CLIPS="
dredy-breakdance man-with-dreadlocks-breakdancing-449
dredy-szampan a-young-cheerful-black-man-with-dreadlocks-opens-a-champagne-51526
dredy-okulary a-young-black-man-with-dreadlocks-and-glasses-looking-at-50612
spiew-lustro black-man-singing-in-the-mirror-101300
chlopaki-styl pair-of-young-men-with-urban-style-40622
barber-taniec young-man-singing-and-dancing-in-a-barbershop-40623
auto-czerwone a-red-sports-car-traveling-along-a-curvy-asphalt-road-52427
"
mkdir -p "$TO" || exit 1
MARK=$(mktemp) || exit 1
trap 'rm -f "$MARK"' EXIT

# Najnowszy film zapisany po otwarciu strony; rozmiar musi stać w miejscu, żeby nie zabrać pliku w trakcie pobierania.
finished() {
  local file size
  file=$(find "$FROM" -maxdepth 1 -type f -newer "$MARK" \( -iname '*.mp4' -o -iname '*.mov' -o -iname '*.webm' \) 2>/dev/null | head -1)
  [ -n "$file" ] || return 1
  size=$(stat -f %z "$file"); sleep 2
  [ "$size" -gt 0 ] && [ "$size" = "$(stat -f %z "$file" 2>/dev/null)" ] || return 1
  ls "$FROM" | grep -qE '\.(crdownload|download|part)$' && return 1
  printf '%s\n' "$file"
}

got=0
while read -r name page <&3; do
  [ -n "$name" ] || continue
  if ls "$TO/$name".* >/dev/null 2>&1; then echo "✓ $name: już jest"; got=$((got + 1)); continue; fi
  touch "$MARK"; sleep 1
  echo "→ $name: kliknij „Download” na otwartej stronie (Enter = pomiń)"
  open "https://mixkit.co/free-stock-video/$page/"
  while :; do
    if file=$(finished); then
      mv -n "$file" "$TO/$name.$(printf '%s' "${file##*.}" | tr 'A-Z' 'a-z')" && echo "✓ $name: pobrany" && got=$((got + 1))
      break
    fi
    if read -r -t 2 _; then echo "– $name: pominięty"; break; fi
  done
done 3<<< "$CLIPS"
echo "Gotowe: $got z 7 w folderze $TO"
