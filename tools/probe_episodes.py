#!/usr/bin/env python3
"""Prints a title's episode list as the site returns it, from the detail and playlist APIs.

Usage: probe_episodes.py <search text>. For checking episode order and naming against the app.
"""
import os, hashlib, json, re, sys, urllib.parse, urllib.request

UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
SITE = os.environ.get("SITE", "kubb.tv")
WEB, API = f"https://www.{SITE}", f"https://m10.{SITE}"
HEADERS = {"User-Agent": UA, "Referer": WEB + "/", "Origin": WEB}


def fetch(url):
    with urllib.request.urlopen(urllib.request.Request(url, headers=HEADERS), timeout=30) as r:
        return r.read().decode("utf-8", "replace")


home = fetch(WEB + "/")
pconf = json.loads(re.search(r'"pConfig"\s*:\s*(\{[^}]*\})', home).group(1))
pub, priv = pconf["publicKey"], pconf["privateKey"][0]


def api(path, query):
    decoded = "&".join(f"{k}={urllib.parse.unquote(v)}" for k, _, v in (p.partition("=") for p in query.split("&")))
    vv = hashlib.md5(f"{pub}&{decoded.lower()}&{priv}".encode()).hexdigest()
    return json.loads(fetch(f"{API}{path}?{query}&vv={vv}&pub={pub}"))


def show(label, eps):
    print(f"\n===== {label}: {len(eps)} episodes")
    if eps:
        print("fields:", sorted(eps[0].keys()))
    for e in eps:
        print(json.dumps({k: v for k, v in e.items() if not isinstance(v, (list, dict))}, ensure_ascii=False)[:400])


title = sys.argv[1]
items = api("/v3/list/briefsearch", "tags=" + urllib.parse.quote(title) + "&orderby=4&page=1&size=36&desc=1&isserial=-1")["data"]["info"][0]["result"]
for it in items[:5]:
    print(json.dumps({k: it.get(k) for k in ("title", "contxt", "key", "lastName")}, ensure_ascii=False))
match = next((it for it in items if it.get("title") == title), items[0])
vid = match.get("contxt") or match.get("key")
d = api("/v3/video/detail", f"cinema=1&device=1&player=CkPlayer&tech=HLS&country=HU&lang=cns&v=1&id={vid}&region=GL.")["data"]["info"][0]
print(json.dumps({k: d.get(k) for k in ("title", "key", "lastName", "cid", "updateweekly")}, ensure_ascii=False))
show("detail playList", d.get("playList") or [])
for taxis in (0, 1):
    lp = api("/v3/video/languagesplaylist", f"cinema=1&vid={vid}&lsk=1&taxis={taxis}&cid=0,1,4,133")
    infos = lp.get("data", {}).get("info") or []
    print(f"\nlanguagesplaylist taxis={taxis}: {len(infos)} info blocks; block keys {[sorted(k for k, v in i.items() if not isinstance(v, list)) for i in infos][:3]}")
    for i, info in enumerate(infos):
        show(f"languagesplaylist taxis={taxis} block {i} ({ {k: info.get(k) for k in ('name', 'language', 'lang', 'title') if k in info} })", info.get("playList") or [])
