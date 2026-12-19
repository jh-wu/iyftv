#!/usr/bin/env python3
"""Prints which hosts the site's web client uses (API, images, video) and whether each resolves.

Reads the homepage and its main script, lists every host name they mention under the site's
domain, and looks each one up with this machine's resolver and with public DNS (Cloudflare and
Google, over HTTPS), so a host that has been dropped from DNS shows up. Makes 2 site requests.
"""
import json, os, re, socket, sys, urllib.request

SITE = os.environ.get("SITE", "kubb.tv")
UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"


def get(url, headers=None):
    req = urllib.request.Request(url, headers={"User-Agent": UA, **(headers or {})})
    try:
        with urllib.request.urlopen(req, timeout=30) as r:
            return r.status, r.geturl(), r.read().decode("utf-8", "replace")
    except urllib.error.HTTPError as e:
        return e.code, e.geturl(), e.read().decode("utf-8", "replace")
    except Exception as e:
        return 0, url, repr(e)


def doh(server, name):
    code, _, body = get(f"{server}?name={name}&type=A", {"Accept": "application/dns-json"})
    try:
        j = json.loads(body)
        return [a["data"] for a in j.get("Answer", [])] or f"status {j.get('Status')}"
    except Exception:
        return f"HTTP {code}"


code, final, home = get(f"https://www.{SITE}/")
print(f"homepage HTTP {code}, ended at {final}, {len(home)} bytes")
texts = {"home": home}
for src in re.findall(r'<script[^>]*src="([^"]+\.js)"', home)[:6]:
    url = src if src.startswith("http") else f"https://www.{SITE}{src if src.startswith('/') else '/' + src}"
    if "/app/main." in url or "main" in url.rsplit("/", 1)[-1]:
        c, _, js = get(url)
        print(f"script {url}: HTTP {c}, {len(js)} bytes")
        texts[url] = js
for name, t in texts.items():
    for k in ["apiHost", "apiUrl", "baseUrl", "baseURL", "ApiUrl", "api_url", "apiDomain", "host"]:
        for mm in list(re.finditer(r'["\']?%s["\']?\s*[:=]\s*["\'`]([^"\'`]{1,120})' % k, t))[:4]:
            print(f"{name}: {k} = {mm.group(1)}")
    for mm in list(re.finditer(r"m\d+\.|//m10|\bapi\.", t))[:6]:
        print(f"{name} @{mm.start()}: {t[max(0, mm.start() - 150):mm.start() + 150]!r}")

hosts = set()
for t in texts.values():
    hosts |= set(h.lower() for h in re.findall(r"(?:[a-z0-9-]+\.)+" + re.escape(SITE), t, re.I))
    hosts |= set(h.lower() for h in re.findall(r"https?://([a-z0-9.-]+\.[a-z]{2,})", t, re.I))
hosts |= {f"m10.{SITE}", f"www.{SITE}", f"static.{SITE}", f"m.{SITE}", f"api.{SITE}"}
print("\nhost: local resolver | cloudflare | google")
for h in sorted(hosts):
    try:
        local = sorted({a[4][0] for a in socket.getaddrinfo(h, 443, socket.AF_INET)})
    except Exception as e:
        local = f"FAIL {e}"
    print(f"{h}: {local} | {doh('https://cloudflare-dns.com/dns-query', h)} | {doh('https://dns.google/resolve', h)}")
