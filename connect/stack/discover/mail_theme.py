"""Wspólna szata graficzna maili Piterfy (stdlib, bez I/O): `render(...)` składa z bloków kompletny mail HTML i jego wersję tekstową.

Cel: każdy mail (alert zdrowia, tydzień, odkrycia, recenzja bloku DJ, test) wygląda jak część tej samej aplikacji: ciemny, zielony pasek
z logo Piterfy, karta z treścią, czytelna stopka. Układ jest na tabelach z inline CSS (Gmail, Apple Mail, Outlook), szerokość do 600 px,
na telefonie (≤ 620 px) bloki się układają pionowo, a w trybie ciemnym (prefers-color-scheme) kolory się odwracają.

Bloki (specyfikacje) buduje się funkcjami `b_*`, a `render` rysuje je dopiero w środku. Dzięki temu przy zbyt dużym HTML-u (Gmail przycina
wiadomości od ok. 102 KB) `render` sam ponawia rysowanie z krótszymi listami („+ N więcej”).

BEZPIECZEŃSTWO: wszystko, co pochodzi z danych (tytuły utworów, nazwy audycji, komunikaty błędów), przechodzi przez `esc`. Jedyne
miejsce na zaufany HTML to opakowanie `Raw`, którego używają wyłącznie funkcje z tego pliku. Obrazki są tylko wbudowane (`cid:`),
bez adresów zewnętrznych i bez śledzenia; linki prowadzą wyłącznie do `public_url` i adresów z danych (po `safe_url`).
"""

from datetime import datetime
from html import escape
from urllib.parse import urlsplit

from mail_logo import LOGO_CID

FONT = "-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,'Helvetica Neue',Arial,sans-serif"
MONO = "SFMono-Regular,Menlo,Consolas,'Liberation Mono',monospace"
MAX_HTML = 88_000                # Gmail przycina wiadomości od ~102 KB; zostawiamy zapas
LIST_LIMITS = (40, 16, 6)        # kolejne próby, gdy HTML jest za duży

# Paleta (jasny motyw jako domyślny; tryb ciemny nadpisują klasy w <style>)
GREEN = "#1db954"                # kolor logo
GREEN_TEXT = "#0d7a36"           # zieleń do tekstu na białym tle (kontrast ≥ 4,5:1)
HEADERS = {                      # (kolor jednolity dla Outlooka, gradient) wg poziomu
    "ok": ("#0f2a1c", "linear-gradient(135deg,#0a1d13 0%,#14452b 100%)"),
    "info": ("#0f2a1c", "linear-gradient(135deg,#0a1d13 0%,#14452b 100%)"),
    "warn": ("#3a2a0a", "linear-gradient(135deg,#2a1d06 0%,#6b4a0a 100%)"),
    "crit": ("#3a1311", "linear-gradient(135deg,#2a0d0b 0%,#7a1f1b 100%)"),
}
LEVELS = {                       # (kolor tekstu, tło, obramowanie, etykieta)
    "crit": ("#b3261e", "#fdecea", "#f5c2bd", "KRYTYCZNE"),
    "warn": ("#8a5300", "#fff4dc", "#f3d9a4", "OSTRZEŻENIE"),
    "ok": ("#0d7a36", "#e6f6ec", "#b8e3c7", "W NORMIE"),
    "info": ("#17508f", "#e8f0fb", "#bfd4f0", "INFORMACJA"),
}
ICONS = {"crit": "●", "warn": "▲", "ok": "✓", "info": "ℹ"}


class Raw(str):
    """Zaufany fragment HTML (już bezpieczny); wszystko inne jest escape'owane."""


def esc(value):
    if isinstance(value, Raw):
        return str(value)
    return escape("" if value is None else str(value), quote=True)


def multiline(value):
    return Raw("<br>".join(esc(line) for line in ("" if value is None else str(value)).split("\n")))


def safe_url(url):
    """Tylko http(s) (i mailto) — nic z `javascript:` ani `data:`; pusty tekst, gdy adres jest niepoprawny."""
    try:
        parts = urlsplit(str(url or "").strip())
    except ValueError:
        return ""
    if parts.scheme in ("http", "https") and parts.netloc:
        return parts.geturl()
    return ""


def level_of(value, default="info"):
    return value if value in LEVELS else default


def plural(n, one, few, many):
    n = abs(int(n))
    if n == 1:
        return one
    return few if 2 <= n % 10 <= 4 and not 12 <= n % 100 <= 14 else many


# ── specyfikacje bloków ──────────────────────────────────────────────────────────────────────────────────────────────

def b_section(title):
    return {"t": "section", "title": title}


def b_para(text, muted=False, small=False):
    return {"t": "para", "text": text, "muted": muted, "small": small}


def b_bullets(items, limit=None):
    return {"t": "bullets", "items": list(items or []), "limit": limit}


def b_kv(rows, limit=None):
    """rows: [(klucz, wartość)]"""
    return {"t": "kv", "rows": list(rows or []), "limit": limit}


def b_stats(items):
    """items: [{"value": "12", "label": "nowe utwory", "delta": 3 | None, "good": "up" | "down" | None}] (do 4 kafelków w rzędzie)."""
    return {"t": "stats", "items": list(items or [])}


def b_alerts(items, limit=None):
    """items: [{"level", "title", "detail", "advice", "command"}]"""
    return {"t": "alerts", "items": list(items or []), "limit": limit}


def b_bars(items, limit=None):
    """items: [{"label", "value": 0..max, "max", "caption", "level"}]"""
    return {"t": "bars", "items": list(items or []), "limit": limit}


def b_callout(text, level="info", title=None):
    return {"t": "callout", "text": text, "level": level, "title": title}


def b_code(text):
    return {"t": "code", "text": text}


def b_tracks(items, limit=None, numbered=False):
    """items: [{"title", "artist", "note"}]"""
    return {"t": "tracks", "items": list(items or []), "limit": limit, "numbered": numbered}


def b_buttons(items):
    """items: [(etykieta, adres, "primary" | "secondary")]"""
    return {"t": "buttons", "items": list(items or [])}


def b_divider():
    return {"t": "divider"}


# ── rysowanie bloków ─────────────────────────────────────────────────────────────────────────────────────────────────

def _eff(b, limit):
    """Limit pozycji bloku: własny (jeśli jest), ale nigdy większy niż limit bieżącej próby rysowania."""
    own = b.get("limit")
    return min(own, limit) if own is not None else limit


def _cap(items, limit):
    items = list(items)
    if limit is not None and len(items) > limit:
        return items[:limit], len(items) - limit
    return items, 0


def _more(n):
    return f'<tr><td class="pf-muted" style="padding:8px 0 0;font-size:13px;color:#5d6c63;">+ {n} więcej</td></tr>' if n else ""


def _r_section(b, limit):
    title = esc(b["title"])
    html = (f'<tr><td style="padding:26px 0 10px;"><div class="pf-accent-t" style="font-size:12px;line-height:1.4;font-weight:700;'
            f'letter-spacing:1.6px;text-transform:uppercase;color:{GREEN_TEXT};">{title}</div></td></tr>')
    return html, [f"", f"{str(b['title']).upper()}", "-" * min(40, max(6, len(str(b['title']))))]


def _r_para(b, limit):
    size = "13px" if b["small"] else "15px"
    cls = "pf-muted" if b["muted"] else "pf-text"
    color = "#5d6c63" if b["muted"] else "#17211b"
    html = f'<tr><td class="{cls}" style="padding:4px 0 8px;font-size:{size};line-height:1.65;color:{color};">{multiline(b["text"])}</td></tr>'
    return html, [str(b["text"])]


def _r_bullets(b, limit):
    items, rest = _cap(b["items"], _eff(b, limit))
    rows = "".join(
        f'<tr><td width="18" valign="top" class="pf-accent-t" style="padding:3px 0;font-size:15px;line-height:1.6;color:{GREEN_TEXT};">•</td>'
        f'<td class="pf-text" style="padding:3px 0;font-size:15px;line-height:1.6;color:#17211b;">{multiline(item)}</td></tr>' for item in items)
    html = ('<tr><td style="padding:0 0 6px;"><table role="presentation" width="100%" cellspacing="0" cellpadding="0" border="0">'
            f'{rows}{_more(rest)}</table></td></tr>')
    text = [f"  • {str(i).replace(chr(10), ' ')}" for i in items] + ([f"  … + {rest} więcej"] if rest else [])
    return html, text


def _r_kv(b, limit):
    rows, rest = _cap(b["rows"], _eff(b, limit))
    body = "".join(
        f'<tr><td class="pf-line-b pf-muted" valign="top" style="padding:9px 12px 9px 0;border-bottom:1px solid #e2e9e4;font-size:14px;'
        f'line-height:1.5;color:#5d6c63;width:38%;">{esc(k)}</td>'
        f'<td class="pf-line-b pf-text" valign="top" style="padding:9px 0;border-bottom:1px solid #e2e9e4;font-size:14px;line-height:1.5;'
        f'color:#17211b;font-weight:600;">{multiline(v)}</td></tr>' for k, v in rows)
    html = ('<tr><td style="padding:0 0 6px;"><table role="presentation" width="100%" cellspacing="0" cellpadding="0" border="0">'
            f'{body}{_more(rest)}</table></td></tr>')
    return html, [f"  {k}: {str(v).replace(chr(10), ' ')}" for k, v in rows] + ([f"  … + {rest} więcej"] if rest else [])


def _delta_html(item):
    delta = item.get("delta")
    if not isinstance(delta, (int, float)) or isinstance(delta, bool):
        return "", ""
    arrow = "↑" if delta > 0 else "↓" if delta < 0 else "→"
    good = item.get("good")
    color = "#0d7a36" if (delta > 0 and good != "down") or (delta < 0 and good == "down") else "#b3261e" if delta else "#5d6c63"
    if delta == 0:
        color = "#5d6c63"
    label = f"{arrow} {abs(int(delta))} vs poprzedni tydzień"
    return f'<div style="margin-top:4px;font-size:12px;line-height:1.3;color:{color};font-weight:600;">{esc(label)}</div>', f" ({label})"


def _r_stats(b, limit):
    items = b["items"][:4]
    if not items:
        return "", []
    cells, text = [], []
    for item in items:
        delta_html, delta_text = _delta_html(item)
        cells.append(
            f'<td class="pf-stat" width="{100 // len(items)}%" valign="top" style="padding:0 4px 8px;">'
            f'<table role="presentation" width="100%" cellspacing="0" cellpadding="0" border="0"><tr>'
            f'<td class="pf-tile" style="background-color:#f4f8f5;border-radius:12px;padding:14px 14px 12px;">'
            f'<div class="pf-text" style="font-size:28px;line-height:1.1;font-weight:800;letter-spacing:-0.8px;color:#17211b;">{esc(item.get("value"))}</div>'
            f'<div class="pf-muted" style="margin-top:4px;font-size:12px;line-height:1.35;color:#5d6c63;">{esc(item.get("label"))}</div>'
            f'{delta_html}</td></tr></table></td>')
        text.append(f"{item.get('value')} {item.get('label')}{delta_text}")
    html = ('<tr><td style="padding:2px 0 6px;"><table role="presentation" width="100%" cellspacing="0" cellpadding="0" border="0"><tr>'
            + "".join(cells) + "</tr></table></td></tr>")
    return html, ["  " + "  ·  ".join(text)]


def _r_alerts(b, limit):
    items, rest = _cap(b["items"], _eff(b, limit))
    html, text = [], []
    for item in items:
        level = level_of(item.get("level"), "warn")
        fg, bg, border, label = LEVELS[level]
        advice = item.get("advice")
        command = item.get("command")
        detail = item.get("detail")
        inner = (f'<div class="pf-l-{level}" style="font-size:11px;line-height:1.4;font-weight:800;letter-spacing:1.4px;color:{fg};">'
                 f'{ICONS[level]}&nbsp; {label}</div>'
                 f'<div class="pf-text" style="margin-top:4px;font-size:16px;line-height:1.4;font-weight:700;color:#17211b;">{multiline(item.get("title"))}</div>')
        if detail:
            inner += f'<div class="pf-muted" style="margin-top:6px;font-size:14px;line-height:1.55;color:#5d6c63;">{multiline(detail)}</div>'
        if advice:
            inner += (f'<div class="pf-text" style="margin-top:10px;font-size:14px;line-height:1.55;color:#17211b;"><strong>Co zrobić:</strong> '
                      f'{multiline(advice)}</div>')
        if command:
            inner += (f'<div style="margin-top:8px;padding:10px 12px;background-color:#0f1a14;border-radius:8px;font-family:{MONO};font-size:12.5px;'
                      f'line-height:1.5;color:#cdebd8;word-break:break-all;">{multiline(command)}</div>')
        html.append(
            f'<tr><td style="padding:0 0 10px;"><table role="presentation" width="100%" cellspacing="0" cellpadding="0" border="0" '
            f'class="pf-b-{level}" style="background-color:{bg};border:1px solid {border};border-radius:12px;"><tr>'
            f'<td width="5" style="width:5px;background-color:{fg};border-radius:12px 0 0 12px;font-size:0;line-height:0;">&nbsp;</td>'
            f'<td style="padding:14px 16px;">{inner}</td></tr></table></td></tr>')
        text += [f"  [{label}] {str(item.get('title')).replace(chr(10), ' ')}"]
        if detail:
            text.append(f"      {str(detail).replace(chr(10), ' ')}")
        if advice:
            text.append(f"      Co zrobić: {str(advice).replace(chr(10), ' ')}")
        if command:
            text.append(f"      $ {str(command).replace(chr(10), chr(10) + '        ')}")
    if rest:
        html.append(f'<tr><td class="pf-muted" style="padding:0 0 6px;font-size:13px;color:#5d6c63;">+ {rest} więcej</td></tr>')
        text.append(f"  … + {rest} więcej")
    return "".join(html), text


def _r_bars(b, limit):
    items, rest = _cap(b["items"], _eff(b, limit))
    rows, text = [], []
    for item in items:
        maximum = item.get("max") or 1
        try:
            fraction = max(0.0, min(1.0, float(item.get("value") or 0) / float(maximum)))
        except (TypeError, ValueError, ZeroDivisionError):
            fraction = 0.0
        percent = max(2, int(round(fraction * 100))) if fraction > 0 else 0
        level = level_of(item.get("level"), "ok")
        color = {"ok": GREEN, "info": "#3b82c4", "warn": "#e0a100", "crit": "#d93025"}[level]
        caption = item.get("caption")
        rows.append(
            f'<tr><td style="padding:6px 0 4px;"><table role="presentation" width="100%" cellspacing="0" cellpadding="0" border="0"><tr>'
            f'<td class="pf-text" style="font-size:14px;line-height:1.4;color:#17211b;font-weight:600;">{esc(item.get("label"))}</td>'
            f'<td class="pf-muted" align="right" style="font-size:13px;line-height:1.4;color:#5d6c63;">{esc(caption) if caption else ""}</td></tr></table></td></tr>'
            f'<tr><td style="padding:0 0 8px;"><table role="presentation" width="100%" cellspacing="0" cellpadding="0" border="0" class="pf-tile" '
            f'style="background-color:#e8efea;border-radius:6px;"><tr>'
            + (f'<td width="{percent}%" style="width:{percent}%;background-color:{color};border-radius:6px;height:8px;font-size:0;line-height:0;">&nbsp;</td>' if percent else "")
            + f'<td style="height:8px;font-size:0;line-height:0;">&nbsp;</td></tr></table></td></tr>')
        text.append(f"  {item.get('label')}" + (f" — {caption}" if caption else "") + f"  [{int(round(fraction * 100))}%]")
    if rest:
        rows.append(_more(rest))
        text.append(f"  … + {rest} więcej")
    html = f'<tr><td style="padding:0 0 4px;"><table role="presentation" width="100%" cellspacing="0" cellpadding="0" border="0">{"".join(rows)}</table></td></tr>'
    return html, text


def _r_callout(b, limit):
    level = level_of(b["level"])
    fg, bg, border, _ = LEVELS[level]
    title = f'<div class="pf-l-{level}" style="font-size:14px;line-height:1.4;font-weight:800;color:{fg};">{ICONS[level]}&nbsp; {esc(b["title"])}</div>' if b["title"] else ""
    body = f'<div class="pf-text" style="{"margin-top:4px;" if title else ""}font-size:14px;line-height:1.6;color:#17211b;">{multiline(b["text"])}</div>'
    html = (f'<tr><td style="padding:2px 0 12px;"><table role="presentation" width="100%" cellspacing="0" cellpadding="0" border="0" class="pf-b-{level}" '
            f'style="background-color:{bg};border:1px solid {border};border-radius:12px;"><tr><td style="padding:14px 16px;">{title}{body}</td></tr></table></td></tr>')
    text = ([f"  {b['title']}"] if b["title"] else []) + [f"  {line}" for line in str(b["text"]).split("\n")]
    return html, text


def _r_code(b, limit):
    html = (f'<tr><td style="padding:2px 0 12px;"><div style="padding:12px 14px;background-color:#0f1a14;border-radius:10px;font-family:{MONO};'
            f'font-size:12.5px;line-height:1.55;color:#cdebd8;word-break:break-all;">{multiline(b["text"])}</div></td></tr>')
    return html, [f"    $ {line}" for line in str(b["text"]).split("\n")]


def _r_tracks(b, limit):
    items, rest = _cap(b["items"], _eff(b, limit))
    rows, text = [], []
    for i, item in enumerate(items, 1):
        title, artist, note = item.get("title"), item.get("artist"), item.get("note")
        number = (f'<td width="30" valign="top" class="pf-muted" style="padding:12px 0;border-bottom:1px solid #e2e9e4;font-size:13px;color:#5d6c63;">{i}</td>'
                  if b["numbered"] else "")
        rows.append(
            f'<tr>{number}<td class="pf-line-b" style="padding:12px 0;border-bottom:1px solid #e2e9e4;word-break:break-word;">'
            f'<div class="pf-text" style="font-size:16px;line-height:1.4;font-weight:700;letter-spacing:-0.2px;color:#17211b;">{esc(title)}</div>'
            + (f'<div class="pf-muted" style="margin-top:2px;font-size:14px;line-height:1.5;color:#5d6c63;">{esc(artist)}</div>' if artist else "")
            + (f'<div class="pf-accent-t" style="margin-top:4px;font-size:12.5px;line-height:1.5;color:{GREEN_TEXT};">{esc(note)}</div>' if note else "")
            + "</td></tr>")
        line = f"  {i}. " if b["numbered"] else "  • "
        text.append(f"{line}{artist + ' — ' if artist else ''}{title}" + (f"  ·  {note}" if note else ""))
    if rest:
        rows.append(_more(rest))
        text.append(f"  … + {rest} więcej")
    html = f'<tr><td style="padding:0 0 6px;"><table role="presentation" width="100%" cellspacing="0" cellpadding="0" border="0">{"".join(rows)}</table></td></tr>'
    return html, text


def _r_buttons(b, limit):
    cells, text = [], []
    for label, url, style in b["items"]:
        url = safe_url(url)
        if not url:
            continue
        if style == "secondary":
            cells.append(f'<td style="padding:0 8px 8px 0;"><table role="presentation" cellspacing="0" cellpadding="0" border="0"><tr>'
                         f'<td class="pf-btn2" align="center" style="border:2px solid {GREEN};border-radius:999px;">'
                         f'<a href="{esc(url)}" class="pf-btn2-a" style="display:inline-block;padding:11px 22px;font-size:15px;line-height:1.2;font-weight:700;'
                         f'color:{GREEN_TEXT};text-decoration:none;border-radius:999px;">{esc(label)}</a></td></tr></table></td>')
        else:
            cells.append(f'<td style="padding:0 8px 8px 0;"><table role="presentation" cellspacing="0" cellpadding="0" border="0"><tr>'
                         f'<td align="center" bgcolor="{GREEN}" style="background-color:{GREEN};border-radius:999px;">'
                         f'<a href="{esc(url)}" style="display:inline-block;padding:13px 26px;font-size:15px;line-height:1.2;font-weight:800;'
                         f'color:#06180d;text-decoration:none;border-radius:999px;">{esc(label)}</a></td></tr></table></td>')
        text.append(f"  {label}: {url}")
    if not cells:
        return "", []
    return ('<tr><td style="padding:10px 0 4px;"><table role="presentation" cellspacing="0" cellpadding="0" border="0"><tr>'
            + "".join(cells) + "</tr></table></td></tr>"), [""] + text


def _r_divider(b, limit):
    return '<tr><td class="pf-line-b" style="padding:10px 0 0;border-bottom:1px solid #e2e9e4;font-size:0;line-height:0;">&nbsp;</td></tr>', ["", "-" * 40]


RENDERERS = {"section": _r_section, "para": _r_para, "bullets": _r_bullets, "kv": _r_kv, "stats": _r_stats, "alerts": _r_alerts, "bars": _r_bars,
             "callout": _r_callout, "code": _r_code, "tracks": _r_tracks, "buttons": _r_buttons, "divider": _r_divider}


# ── szkielet wiadomości ──────────────────────────────────────────────────────────────────────────────────────────────

STYLE = """
:root{color-scheme:light dark;supported-color-schemes:light dark;}
body{margin:0;padding:0;-webkit-text-size-adjust:100%;-ms-text-size-adjust:100%;}
table{border-collapse:collapse;mso-table-lspace:0;mso-table-rspace:0;}
img{border:0;outline:none;text-decoration:none;-ms-interpolation-mode:bicubic;}
a{color:#0d7a36;}
@media only screen and (max-width:620px){
  .pf-wrap{width:100%!important;max-width:100%!important;}
  .pf-pad{padding-left:20px!important;padding-right:20px!important;}
  .pf-h1{font-size:25px!important;}
  .pf-stat{display:block!important;width:100%!important;padding:0 0 8px!important;}
  .pf-outer{padding:12px 8px!important;}
}
@media (prefers-color-scheme:dark){
  .pf-page{background-color:#0a0e0c!important;}
  .pf-card{background-color:#131a16!important;}
  .pf-text{color:#e9f1ec!important;}
  .pf-muted{color:#9fb0a6!important;}
  .pf-line-b{border-color:#243029!important;}
  .pf-tile{background-color:#19221d!important;}
  .pf-accent-t,.pf-accent-t a{color:#4ade80!important;}
  .pf-foot{background-color:#0d1310!important;}
  .pf-b-crit{background-color:#2e1513!important;border-color:#5a2723!important;}
  .pf-b-warn{background-color:#2b2210!important;border-color:#55431a!important;}
  .pf-b-ok{background-color:#12261a!important;border-color:#24472f!important;}
  .pf-b-info{background-color:#14222f!important;border-color:#2a4660!important;}
  .pf-l-crit{color:#ff9a92!important;}
  .pf-l-warn{color:#ffcf7a!important;}
  .pf-l-ok{color:#7ee0a1!important;}
  .pf-l-info{color:#9cc4f5!important;}
  .pf-btn2{border-color:#4ade80!important;}
  .pf-btn2-a{color:#4ade80!important;}
  a{color:#4ade80;}
}
"""


def _logo_img(size, radius=None):
    radius = radius if radius is not None else size // 2
    return (f'<img src="cid:{LOGO_CID}" width="{size}" height="{size}" alt="Piterfy" '
            f'style="display:block;width:{size}px;height:{size}px;border:0;border-radius:{radius}px;">')


def _fmt_time(now):
    try:
        if isinstance(now, str):
            stamp = datetime.fromisoformat(now)
        else:
            stamp = datetime.fromtimestamp(now) if isinstance(now, (int, float)) else now
        return stamp.strftime("%d.%m.%Y %H:%M")
    except (TypeError, ValueError, OSError, OverflowError, AttributeError):
        return ""


def _render_once(kind, title, preheader, blocks, cta, footer_note, level, subtitle, label, now, server_name, public_url, limit):
    level = level_of(level, "ok")
    solid, gradient = HEADERS[level]
    label = (label or kind or "").strip()
    rendered = [RENDERERS[b["t"]](b, limit) for b in blocks if isinstance(b, dict) and b.get("t") in RENDERERS]
    body_html = "".join(h for h, _ in rendered)
    cta_html, cta_text = ("", [])
    if cta:
        cta_html, cta_text = _r_buttons({"items": [(cta[0], cta[1], "primary")]}, limit)
    link = safe_url(public_url)
    time_label = _fmt_time(now)
    foot_parts = [esc(server_name or "Piterfy")]
    if time_label:
        foot_parts.append(esc(time_label))
    foot_line = " · ".join(foot_parts)
    note = esc(footer_note) if footer_note else "Ta wiadomość została wysłana automatycznie przez Twój serwer Piterfy."
    foot_link = f' · <a href="{esc(link)}" style="color:{GREEN_TEXT};text-decoration:underline;">Otwórz Piterfy</a>' if link else ""
    preheader_html = esc(preheader or "")
    pad = "&#8199;&#847;" * 40               # wypełnienie, żeby klient poczty nie dociągał treści do podglądu
    subtitle_html = (f'<div style="margin-top:10px;font-size:14px;line-height:1.5;color:#b9d7c5;">{esc(subtitle)}</div>' if subtitle else "")
    html = f'''<!doctype html>
<html lang="pl" xmlns="http://www.w3.org/1999/xhtml"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="color-scheme" content="light dark"><meta name="supported-color-schemes" content="light dark"><meta http-equiv="X-UA-Compatible" content="IE=edge">
<title>{esc(title)}</title><style>{STYLE}</style></head>
<body class="pf-page" style="margin:0;padding:0;background-color:#eef3ef;font-family:{FONT};">
<div style="display:none;max-height:0;max-width:0;overflow:hidden;opacity:0;mso-hide:all;font-size:1px;line-height:1px;color:#eef3ef;">{preheader_html}{pad}</div>
<table role="presentation" width="100%" cellspacing="0" cellpadding="0" border="0" class="pf-page" bgcolor="#eef3ef" style="background-color:#eef3ef;"><tr><td class="pf-outer" align="center" style="padding:28px 12px;">
<table role="presentation" class="pf-wrap" width="600" cellspacing="0" cellpadding="0" border="0" style="width:600px;max-width:600px;">
<tr><td class="pf-pad" bgcolor="{solid}" style="padding:26px 32px 28px;background-color:{solid};background-image:{gradient};border-radius:18px 18px 0 0;">
<table role="presentation" cellspacing="0" cellpadding="0" border="0"><tr>
<td valign="middle" style="padding-right:12px;">{_logo_img(46)}</td>
<td valign="middle"><div style="font-size:22px;line-height:1.1;font-weight:800;letter-spacing:-0.5px;color:#ffffff;">Piterfy</div>
<div style="margin-top:3px;font-size:11px;line-height:1.3;font-weight:700;letter-spacing:2.2px;color:{GREEN};">{esc(label.upper()) if label else "SERWER"}</div></td>
</tr></table>
<h1 class="pf-h1" style="margin:22px 0 0;font-size:29px;line-height:1.15;font-weight:800;letter-spacing:-0.9px;color:#ffffff;">{esc(title)}</h1>{subtitle_html}
</td></tr>
<tr><td class="pf-pad pf-card" bgcolor="#ffffff" style="padding:8px 32px 30px;background-color:#ffffff;">
<table role="presentation" width="100%" cellspacing="0" cellpadding="0" border="0">{body_html}{cta_html}</table>
</td></tr>
<tr><td class="pf-pad pf-foot" bgcolor="#f4f8f5" style="padding:20px 32px 22px;background-color:#f4f8f5;border-radius:0 0 18px 18px;">
<table role="presentation" width="100%" cellspacing="0" cellpadding="0" border="0"><tr>
<td width="30" valign="top" style="padding-right:10px;">{_logo_img(22)}</td>
<td class="pf-muted" valign="top" style="font-size:12px;line-height:1.65;color:#5d6c63;"><strong class="pf-text" style="color:#17211b;">Piterfy</strong> · {foot_line}{foot_link}<br>{note}</td>
</tr></table></td></tr>
</table></td></tr></table></body></html>'''
    text_lines = [f"PITERFY · {label.upper()}" if label else "PITERFY", "=" * 40, str(title)]
    if subtitle:
        text_lines.append(str(subtitle))
    for _, lines in rendered:
        text_lines += lines
    text_lines += cta_text
    text_lines += ["", "-" * 40, f"Piterfy · {server_name or 'Piterfy'}" + (f" · {time_label}" if time_label else "")]
    if link:
        text_lines.append(f"Otwórz Piterfy: {link}")
    text_lines.append(str(footer_note) if footer_note else "Ta wiadomość została wysłana automatycznie przez Twój serwer Piterfy.")
    return html, "\n".join(text_lines).strip() + "\n"


def render(kind, title, preheader, blocks, cta=None, footer_note=None, level="ok", subtitle=None, label=None, now=None,
           server_name=None, public_url=None):
    """(html, text). `kind`: krótka nazwa rodzaju (np. „health”, „weekly”); `label`: napis w nagłówku (domyślnie `kind`);
    `cta`: (etykieta, adres) głównego przycisku; `level`: ok | info | warn | crit (kolor nagłówka). HTML ≤ ~88 KB: gdy wychodzi
    większy, listy są skracane („+ N więcej”) w kolejnych próbach."""
    html = text = ""
    for limit in LIST_LIMITS:
        html, text = _render_once(kind, title, preheader, blocks, cta, footer_note, level, subtitle, label, now, server_name, public_url, limit)
        if len(html.encode("utf-8")) <= MAX_HTML:
            break
    return html, text
