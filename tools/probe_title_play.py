#!/usr/bin/env python3
"""Follows every episode of one title (or the first N) from the play API to a video segment.

Usage: probe_title_play.py <title>[|<title>..] [max episodes]. REGIONS (e.g. "AU,GL.")
overrides the regions asked for, to see the links handed to visitors elsewhere. Shows whether some episodes of a
title fail on the site's side (no HLS link, error message, chunklist or segment refused)
while others play, the way the app requests them (region from the homepage, then GL.).
"""
import os, hashlib, json, re, sys, urllib.parse, urllib.request

UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
SITE = os.environ.get("SITE", "kubb.tv")
WEB, API = f"https://www.{SITE}", f"https://m10.{SITE}"
HEADERS = {"User-Agent": UA, "Referer": WEB + "/", "Origin": WEB}


def fetch(url, headers=HEADERS, limit=None):
    try:
        with urllib.request.urlopen(urllib.request.Request(url, headers=headers), timeout=30) as r:
            return r.status, r.read(limit) if limit else r.read()
    except urllib.error.HTTPError as e:
        return e.code, e.read(300)
    except Exception as e:
        return 0, repr(e).encode()


home = fetch(WEB + "/")[1].decode("utf-8", "replace")
pconf = json.loads(re.search(r'"pConfig"\s*:\s*(\{[^}]*\})', home).group(1))
pub, priv = pconf["publicKey"], pconf["privateKey"][0]
m = re.search(r'"switch-region"\s*:\s*\[\s*\{[^}]*?"regionCode"\s*:\s*"([^"]+)"', home)
region = m.group(1) if m else None
print("region", region)


def sign(query):
    decoded = "&".join(f"{k}={urllib.parse.unquote(v)}" for k, _, v in (p.partition("=") for p in query.split("&")))
    return hashlib.md5(f"{pub}&{decoded.lower()}&{priv}".encode()).hexdigest()


def api(path, query):
    code, body = fetch(f"{API}{path}?{query}&vv={sign(query)}&pub={pub}")
    try:
        return json.loads(body)
    except Exception:
        return {"http": code, "body": body[:200].decode("utf-8", "replace")}


def hls(o, out):
    if isinstance(o, dict):
        if o.get("isHls") is True and isinstance(o.get("result"), str):
            out.append(o["result"])
        for v in o.values():
            hls(v, out)
    elif isinstance(o, list):
        for v in o:
            hls(v, out)
    return out


def follow(url, referer, depth=0):
    """Returns a one-line verdict for a playlist URL, down to its first segment."""
    if "&vv=" not in url:
        q = urllib.parse.urlparse(url).query
        url = f"{url}&vv={sign(q)}&pub={pub}" if q else url
    h = dict(HEADERS, Referer=referer)
    code, body = fetch(url, h)
    t = body.decode("utf-8", "replace")
    host = urllib.parse.urlparse(url).netloc
    if code != 200 or "#EXTM3U" not in t:
        return f"{host} playlist HTTP {code} {t[:120]!r}"
    refs = [l for l in t.splitlines() if l and not l.startswith("#")]
    if not refs:
        return f"{host} playlist empty"
    nxt = urllib.parse.urljoin(url, refs[0])
    if ".m3u8" in refs[0] and depth < 3:
        return follow(nxt, referer, depth + 1)
    durations = sum(float(x) for x in re.findall(r"#EXTINF:([\d.]+)", t))
    c, sb = fetch(nxt, h, limit=16)
    return f"{host} OK {len(refs)} segments {durations/60:.1f} min; first segment HTTP {c} {sb[:4].hex()}"


limit = int(sys.argv[2]) if len(sys.argv) > 2 else 60
regions = [r for r in os.environ.get("REGIONS", "").split(",") if r] or [x for x in (region, "GL.") if x]


OTHER_HOSTS = [h for h in os.environ.get("OTHER_HOSTS", "sss1872-e1.pipecdn.vip,sss111-e1.pipecdn.vip,sss100-e1.pipecdn.vip,cs100-e1.pipecdn.vip").split(",") if h]


def addresses(host):
    import socket
    try:
        return sorted({a[4][0] for a in socket.getaddrinfo(host, 443)})
    except Exception as e:
        return repr(e)


def probe(title):
    items = api("/v3/list/briefsearch", "tags=" + urllib.parse.quote(title) + "&orderby=4&page=1&size=36&desc=1&isserial=-1")["data"]["info"][0]["result"]
    for it in items[:6]:
        print(json.dumps({k: it.get(k) for k in ("title", "contxt", "key", "lastName")}, ensure_ascii=False))
    match = next((it for it in items if it.get("title") == title), items[0])
    vid = match.get("contxt") or match.get("key")
    lp = api("/v3/video/languagesplaylist", f"cinema=1&vid={vid}&lsk=1&taxis=1&cid=0,1,4,133")
    eps = [e for info in (lp.get("data", {}).get("info") or []) for e in (info.get("playList") or [])]
    if not eps:
        d = api("/v3/video/detail", f"cinema=1&device=1&player=CkPlayer&tech=HLS&country=HU&lang=cns&v=1&id={vid}&region=GL.")
        eps = d["data"]["info"][0].get("playList") or []
    print(f"{title} {vid}: {len(eps)} episodes")
    for e in eps[:limit]:
        referer = f"{WEB}/play/{vid}?id={e['key']}"
        line = [f"\n--- {e.get('name')} key={e['key']} " + json.dumps({k: v for k, v in e.items() if k not in ('name', 'key') and not isinstance(v, (list, dict))}, ensure_ascii=False)[:200]]
        for r in regions:
            play = api("/v3/video/play", f"cinema=1&id={e['key']}&a=0&lang=none&usersign=1&region={r}&device=1&isMasterSupport=1")
            data = play.get("data") or {}
            urls = hls(play, [])
            line.append(f"  region {r}: code={data.get('code')} msg={data.get('msg')!r} hls={len(urls)}")
            if not urls:
                line.append("    " + json.dumps(play, ensure_ascii=False)[:600])
            for u in list(dict.fromkeys(urls))[:2]:
                line.append("    " + u[:110])
                line.append("    -> " + follow(u, referer))
                m = re.match(r"https?://([A-Za-z0-9]+-e\d+)\.([a-z0-9]+\.vip)/", u)
                if m:
                    host = f"{m.group(1)}.{m.group(2)}"
                    line.append(f"    {host} resolves to {addresses(host)}")
                    for other in OTHER_HOSTS:
                        if other != host:
                            line.append(f"    same link on {other} ({addresses(other)}) -> " + follow(u.replace(host, other, 1), referer))
        print("\n".join(line), flush=True)


for t in sys.argv[1].split("|"):
    print(f"\n========== {t}", flush=True)
    try:
        probe(t)
    except Exception as e:
        print("failed:", repr(e))
