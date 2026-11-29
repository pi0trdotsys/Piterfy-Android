"""Czy są nowsze obrazy kontenerów Piterfy? Raz w tygodniu (bez automatycznej aktualizacji, tylko informacja).

Discover nie ma dostępu do dockera, więc na serwerze skrypt `ops/containers-report.sh` zapisuje `DATA_DIR/containers.json`:
{"generated", "containers": [{"container","service","config_image","image_id","repo_digests":[…],"version","built":bool,
"base_image","base_repo_digests":[…]}]}. Ten moduł porównuje to z rejestrami (Docker Hub, ghcr.io, quay.io…; API v2, anonimowy
token) i zwraca {"checked","updates":[{"name","current","latest","kind","image"}],"items":[…],"errors":n}.

Rodzaje aktualizacji: "major" / "minor" / "patch" (nowszy numer wersji niż etykieta `org.opencontainers.image.version`
działającego obrazu) oraz "digest" (ten sam znacznik, ale w rejestrze jest już inny obraz). Dla obrazów budowanych lokalnie
(Caddy, beets) sprawdzamy obraz bazowy z Dockerfile. Wszystko poza `http_fetch` jest czyste (sieć wstrzykiwana), a każdy błąd
jednego obrazu trafia do raportu i nie psuje reszty.
"""

import hashlib
import json
import os
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from datetime import datetime
from pathlib import Path

REPORT_FILE = "containers.json"
CHECK_FILE = "containers-check.json"
ACCEPT = ", ".join(("application/vnd.oci.image.index.v1+json", "application/vnd.docker.distribution.manifest.list.v2+json",
                    "application/vnd.oci.image.manifest.v1+json", "application/vnd.docker.distribution.manifest.v2+json"))
HUB = "registry-1.docker.io"
VERSION_TAG = re.compile(r"^v?\d+(?:\.\d+){1,3}$")        # tylko „czyste” wersje: bez -alpine, -rc1 itd.
TAG_PAGES_MAX = 10


# ── adresy obrazów ──

def parse_ref(ref):
    """{"host","repo","tag","digest"} z „deluan/navidrome:latest”, „python:3.12-alpine@sha256:…”, „ghcr.io/o/i:1”; None, gdy pusty."""
    ref = (ref or "").strip()
    if not ref:
        return None
    digest = None
    if "@" in ref:
        ref, digest = ref.split("@", 1)
    first, _, rest = ref.partition("/")
    if rest and ("." in first or ":" in first or first == "localhost"):
        host, path = first, rest
    else:
        host, path = "docker.io", ref
    tag = "latest"
    last = path.rsplit("/", 1)[-1]
    if ":" in last:
        path, tag = path.rsplit(":", 1)
    if host in ("docker.io", "index.docker.io", "registry-1.docker.io"):
        host = HUB
        if "/" not in path:
            path = "library/" + path
    return {"host": host, "repo": path, "tag": tag, "digest": digest}


def is_remote(ref):
    """Czy da się pytać rejestr o ten obraz (lokalnie zbudowany „piterfy-caddy” nie ma rejestru)."""
    parsed = parse_ref(ref)
    if not parsed:
        return False
    # obraz zbudowany lokalnie (np. „piterfy-caddy”) nie ma rejestru: Docker Hub zna tylko „library/piterfy-…” z naszego skrótu
    return not (parsed["host"] == HUB and parsed["repo"].startswith("library/piterfy-"))


# ── wersje ──

def parse_version(text):
    """Krotka liczb z „v0.64.0”, „0.26.0.0+e42a525d”, „2.11.4”; None, gdy to nie jest wersja."""
    text = (text or "").strip().split("+", 1)[0].lstrip("vV")
    if not re.fullmatch(r"\d+(?:\.\d+){0,3}", text):
        return None
    return tuple(int(x) for x in text.split("."))


def _norm(version):
    version = tuple(version)
    while len(version) > 1 and version[-1] == 0:
        version = version[:-1]
    return version


def classify(current, latest):
    """"major" | "minor" | "patch" | None (gdy `latest` nie jest nowsza)."""
    if current is None or latest is None:
        return None
    width = max(len(current), len(latest), 3)
    a, b = current + (0,) * (width - len(current)), latest + (0,) * (width - len(latest))
    if b <= a:
        return None
    for index, (x, y) in enumerate(zip(a, b)):
        if x != y:
            return "major" if index == 0 else "minor" if index == 1 else "patch"
    return None


def newest_version_tag(tags, current):
    """Najwyższy czysty tag wersji nowszy niż `current` (bez dopisków typu -alpine); (tag, krotka) albo None."""
    best = None
    for tag in tags or []:
        if not isinstance(tag, str) or not VERSION_TAG.match(tag):
            continue
        version = parse_version(tag)
        if version is None or classify(current, version) is None:
            continue
        if best is None or _norm(version) > _norm(best[1]) or (_norm(version) == _norm(best[1]) and len(tag) > len(best[0])):
            best = (tag, version)
    return best


def short_digest(digest):
    digest = (digest or "").split("@")[-1]
    return digest[:19] + "…" if digest.startswith("sha256:") else (digest[:12] or "?")


# ── rejestr ──

def http_fetch(url, headers=None, timeout=20):
    """(status, nagłówki małymi literami, ciało). Błędy HTTP zwraca jako status, błędy sieci rzucają."""
    request = urllib.request.Request(url, headers=headers or {})
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            return response.status, {k.lower(): v for k, v in response.headers.items()}, response.read()
    except urllib.error.HTTPError as e:
        return e.code, {k.lower(): v for k, v in (e.headers or {}).items()}, e.read() if e.fp else b""


class Registry:
    """Klient API v2 z anonimowym tokenem (Docker Hub, ghcr.io, quay.io…); `fetch(url, headers)` jest wstrzykiwane."""

    def __init__(self, fetch=http_fetch):
        self.fetch = fetch
        self.tokens = {}

    def _token(self, challenge):
        match = dict(re.findall(r'(\w+)="([^"]*)"', challenge or ""))
        realm = match.get("realm")
        if not realm:
            return None
        key = (realm, match.get("service"), match.get("scope"))
        if key not in self.tokens:
            query = {k: v for k, v in (("service", match.get("service")), ("scope", match.get("scope"))) if v}
            status, _, body = self.fetch(realm + ("?" + urllib.parse.urlencode(query) if query else ""), {})
            self.tokens[key] = None
            if status == 200:
                data = json.loads(body.decode("utf-8") or "{}")
                self.tokens[key] = data.get("token") or data.get("access_token")
        return self.tokens[key]

    def get(self, url, accept=None):
        headers = {"User-Agent": "piterfy-containers-check"}
        if accept:
            headers["Accept"] = accept
        status, response, body = self.fetch(url, headers)
        if status == 401:
            token = self._token(response.get("www-authenticate"))
            if token:
                status, response, body = self.fetch(url, {**headers, "Authorization": "Bearer " + token})
        return status, response, body

    def digest(self, parsed):
        """Skrót manifestu (lub listy manifestów) dla znacznika obrazu; rzuca RuntimeError, gdy rejestr go nie zna."""
        status, headers, body = self.get(f"https://{parsed['host']}/v2/{parsed['repo']}/manifests/{parsed['tag']}", ACCEPT)
        if status != 200:
            raise RuntimeError(f"manifest {parsed['repo']}:{parsed['tag']} → HTTP {status}")
        return headers.get("docker-content-digest") or "sha256:" + hashlib.sha256(body).hexdigest()

    def tags(self, parsed):
        out, url = [], f"https://{parsed['host']}/v2/{parsed['repo']}/tags/list?n=1000"
        for _ in range(TAG_PAGES_MAX):
            status, headers, body = self.get(url)
            if status != 200:
                raise RuntimeError(f"lista znaczników {parsed['repo']} → HTTP {status}")
            out += json.loads(body.decode("utf-8") or "{}").get("tags") or []
            link = headers.get("link") or ""
            match = re.search(r'<([^>]+)>;\s*rel="next"', link)
            if not match:
                break
            nxt = match.group(1)
            url = nxt if nxt.startswith("http") else f"https://{parsed['host']}{nxt}"
        return out


# ── sprawdzanie ──

def short_name(item):
    name = item.get("service") or item.get("container") or "?"
    return name[len("piterfy-"):] if name.startswith("piterfy-") else name


def check_item(item, registry):
    """Wynik dla jednego kontenera: {"name","image","status": ok|update|unknown|error,"current","latest","kind","error"}."""
    name = short_name(item)
    built = bool(item.get("built"))
    ref = (item.get("base_image") if built else item.get("config_image")) or ""
    local = list(item.get("base_repo_digests") if built else item.get("repo_digests") or [])
    version_text = item.get("version")
    current_version = parse_version(version_text)
    out = {"name": name, "image": ref, "status": "unknown", "current": version_text or None, "latest": None, "kind": None, "error": None}
    parsed = parse_ref(ref) if is_remote(ref) else None
    if not parsed:
        out["error"] = "obraz zbudowany lokalnie bez obrazu bazowego" if built else "obraz bez rejestru"
        return out
    try:
        remote = registry.digest(parsed)
        have = [d.split("@")[-1] for d in local]
        changed = None if not have else remote not in have
        newer = None
        if current_version is not None and (parsed["tag"] == "latest" or parse_version(parsed["tag"]) is not None):
            newer = newest_version_tag(registry.tags(parsed), current_version)
        if newer:
            out.update(status="update", kind=classify(current_version, newer[1]), latest=newer[0].lstrip("vV"),
                       current=".".join(str(x) for x in current_version))
        elif changed:
            current = ".".join(str(x) for x in current_version) if current_version else (short_digest(have[0]) if have else None)
            out.update(status="update", kind="digest", latest="nowy obraz", current=current)
        else:
            out["status"] = "ok" if changed is False else "unknown"
            if changed is None:
                out["error"] = ("nie znam skrótu obrazu bazowego (przebuduj z --pull, żeby go poznać)" if built
                                else "brak lokalnego skrótu obrazu do porównania")
    except Exception as e:  # jeden obraz nie może zepsuć sprawdzenia pozostałych
        out.update(status="error", error=f"{type(e).__name__}: {str(e)[:100]}")
    return out


def merge_updates(updates):
    """Kilka kontenerów na tym samym obrazie (np. discover i connect na python:3.12-alpine) to jedna aktualizacja: „discover, connect”."""
    merged, order = {}, []
    for row in updates:
        key = (row["image"], row["current"], row["latest"], row["kind"])
        if key in merged:
            merged[key]["name"] += ", " + row["name"]
        else:
            merged[key] = dict(row)
            order.append(key)
    return [merged[key] for key in order]


def check(report, registry=None, now=None):
    """Całe sprawdzenie z raportu serwera. Nigdy nie rzuca."""
    registry = registry or Registry()
    now = time.time() if now is None else now
    items = []
    containers = report.get("containers") if isinstance(report, dict) else None
    for item in containers if isinstance(containers, list) else []:
        if isinstance(item, dict):
            items.append(check_item(item, registry))
    updates = merge_updates([{"name": i["name"], "current": i["current"], "latest": i["latest"], "kind": i["kind"], "image": i["image"]}
                             for i in items if i["status"] == "update"])
    return {"v": 1, "checked": datetime.fromtimestamp(now).astimezone().isoformat(timespec="minutes"), "checked_at": now,
            "report_generated": (report or {}).get("generated") if isinstance(report, dict) else None,
            "updates": updates, "items": items, "errors": sum(1 for i in items if i["status"] == "error")}


# ── pliki ──

def load_report(path):
    try:
        data = json.loads(Path(path).read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return None
    return data if isinstance(data, dict) and isinstance(data.get("containers"), list) else None


def save_check(path, result):
    path = Path(path)
    tmp = path.with_suffix(".tmp")
    tmp.write_text(json.dumps(result, ensure_ascii=False), encoding="utf-8")
    os.replace(tmp, path)


def render(result):
    """Tabela tekstowa dla `--containers` i `update.sh check`."""
    lines = []
    for item in result.get("items", []):
        if item["status"] == "update":
            lines.append(f"  ⬆  {item['name']:<12} {item.get('current') or '?'} → {item.get('latest')}  ({item['kind']})  {item['image']}")
        elif item["status"] == "ok":
            lines.append(f"  ✓  {item['name']:<12} aktualny  {item['image']}")
        else:
            lines.append(f"  ?  {item['name']:<12} {item.get('error') or 'nie wiadomo'}")
    head = f"Sprawdzono {result.get('checked')}: " + (f"{len(result['updates'])} do aktualizacji" if result.get("updates") else "wszystko aktualne")
    return "\n".join([head, *lines])


class FakeRegistry(Registry):
    """Rejestr z pliku JSON {"digests": {"repo:tag": "sha256:…"}, "tags": {"repo": [...]}} do testów offline (update.test.sh)."""

    def __init__(self, data):
        super().__init__(None)
        self.data = data

    def digest(self, parsed):
        try:
            return self.data["digests"][f"{parsed['repo']}:{parsed['tag']}"]
        except KeyError:
            raise RuntimeError(f"manifest {parsed['repo']}:{parsed['tag']} → HTTP 404")

    def tags(self, parsed):
        return list((self.data.get("tags") or {}).get(parsed["repo"], []))


def main(argv=None):
    argv = list(sys.argv[1:] if argv is None else argv)
    if not argv or argv[0] != "check" or "--report" not in argv:
        print("użycie: containers.py check --report PLIK [--fake PLIK] [--json]", file=sys.stderr)
        return 1
    report = load_report(argv[argv.index("--report") + 1])
    if report is None:
        print("brak albo uszkodzony raport kontenerów", file=sys.stderr)
        return 2
    registry = FakeRegistry(json.loads(Path(argv[argv.index("--fake") + 1]).read_text(encoding="utf-8"))) if "--fake" in argv else Registry()
    result = check(report, registry)
    print(json.dumps(result, ensure_ascii=False, indent=2) if "--json" in argv else render(result))
    return 0


if __name__ == "__main__":
    sys.exit(main())
