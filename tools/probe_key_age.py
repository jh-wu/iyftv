#!/usr/bin/env python3
"""Checks whether the site's signing keys go stale while the app keeps them.

Usage: probe_key_age.py <title> <minutes>. Reads the keys once, then every 10 minutes asks
for an episode's stream with those old keys and follows the link to a segment, the way
the app does when it moves to the next episode; for comparison it does the same with keys
read afresh. Episodes of 新聊斋 run ~45 minutes, so a next episode is requested with keys
at least that old.
"""
import os, hashlib, json, re, sys, time, urllib.parse, urllib.request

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


def keys():
    home = fetch(WEB + "/")[1].decode("utf-8", "replace")
    p = json.loads(re.search(r'"pConfig"\s*:\s*(\{[^}]*\})', home).group(1))
    return p["publicKey"], p["privateKey"][0]


def signed(query, k):
    decoded = "&".join(f"{a}={urllib.parse.unquote(v)}" for a, _, v in (p.partition("=") for p in query.split("&")))
    return f"{query}&vv={hashlib.md5(f'{k[0]}&{decoded.lower()}&{k[1]}'.encode()).hexdigest()}&pub={k[0]}"


def api(path, query, k):
    code, body = fetch(f"{API}{path}?{signed(query, k)}")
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


def follow(url, k, referer, depth=0):
    if depth == 0 and "?" in url and "&vv=" not in url:
        base, q = url.split("?", 1)
        url = f"{base}?{signed(q, k)}"
    h = dict(HEADERS, Referer=referer)
    code, body = fetch(url, h)
    t = body.decode("utf-8", "replace")
    if code != 200 or "#EXTM3U" not in t:
        return f"playlist HTTP {code} {t[:150]!r}"
    refs = [l for l in t.splitlines() if l and not l.startswith("#")]
    nxt = urllib.parse.urljoin(url, refs[0])
    if ".m3u8" in refs[0] and depth < 3:
        return follow(nxt, k, referer, depth + 1)
    c, sb = fetch(nxt, h, limit=16)
    return f"OK {len(refs)} segments; segment HTTP {c} {sb[:4].hex()}"


def attempt(label, k, vid, ep):
    play = api("/v3/video/play", f"cinema=1&id={ep}&a=0&lang=none&usersign=1&region=GL.&device=1&isMasterSupport=1", k)
    data = play.get("data") or {}
    urls = hls(play, [])
    out = f"  {label} pub={k[0][:10]}: play code={data.get('code')} msg={data.get('msg')!r} hls={len(urls)}"
    if urls:
        out += " -> " + follow(urls[0], k, f"{WEB}/play/{vid}?id={ep}")
    else:
        out += " " + json.dumps(play, ensure_ascii=False)[:300]
    print(out, flush=True)


title, minutes = sys.argv[1], int(sys.argv[2])
old = keys()
items = api("/v3/list/briefsearch", "tags=" + urllib.parse.quote(title) + "&orderby=4&page=1&size=36&desc=1&isserial=-1", old)["data"]["info"][0]["result"]
vid = next((it for it in items if it.get("title") == title), items[0]).get("contxt")
lp = api("/v3/video/languagesplaylist", f"cinema=1&vid={vid}&lsk=1&taxis=1&cid=0,1,4,133", old)
eps = [e["key"] for info in (lp.get("data", {}).get("info") or []) for e in (info.get("playList") or [])]
print(title, vid, len(eps), "episodes")
start = time.time()
step = 0
while True:
    age = (time.time() - start) / 60
    ep = eps[min(step + 1, len(eps) - 1)]
    print(f"\n--- keys {age:.0f} min old, episode {ep}", flush=True)
    attempt("old keys", old, vid, ep)
    if step % 2 == 1 or age >= minutes:
        attempt("fresh keys", keys(), vid, ep)
        attempt("old keys after a fresh read", old, vid, ep)
    if age >= minutes:
        break
    step += 1
    time.sleep(600)
