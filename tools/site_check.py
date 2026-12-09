#!/usr/bin/env python3
"""Light check of whether the site lets this machine in, before running the full tests.

The full device tests make hundreds of requests, and kubb.tv answers a burst of them with its
"访问过量" (too many visits) challenge. This makes one homepage request and, only if that is
clear, follows one title to its first video segment. Last line: "SITE CHECK: clear" or
"SITE CHECK: blocked (reason)"; the exit status is 0 only when clear.
"""
import os, re, subprocess, sys, urllib.request

SITE = os.environ.get("SITE", "kubb.tv")
UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"


def homepage_problem():
    req = urllib.request.Request(f"https://www.{SITE}/", headers={"User-Agent": UA})
    try:
        with urllib.request.urlopen(req, timeout=30) as r:
            final, code, body = r.geturl(), r.status, r.read().decode("utf-8", "replace")
    except urllib.error.HTTPError as e:
        final, code, body = e.geturl(), e.code, e.read(4000).decode("utf-8", "replace")
    except Exception as e:
        return f"homepage unreachable: {e!r}"
    print(f"homepage: HTTP {code}, ended at {final}")
    if "/challenge" in final or "访问过量" in body:
        return "homepage sends this machine to the 访问过量 challenge"
    if "Just a moment" in body:
        return f"Cloudflare challenge (HTTP {code})"
    if code != 200 or '"pConfig"' not in body:
        return f"homepage HTTP {code} without the site's config"
    return None


def video_problem():
    probe = os.path.join(os.path.dirname(os.path.abspath(__file__)), "probe_play.py")
    out = subprocess.run([sys.executable, probe, "沉默的证人"], capture_output=True, text=True, timeout=300).stdout
    segs = re.findall(r"^segment .*-> HTTP (\d+)", out, re.M)
    lists = re.findall(r"^===== playlist .*-> HTTP (\d+)", out, re.M)
    print(f"沉默的证人: playlists HTTP {lists}, segments HTTP {segs}")
    if "访问过量" in out or "/challenge" in out:
        return "the site API sends this machine to the 访问过量 challenge"
    if "200" not in segs:
        return "no video segment of 沉默的证人 loaded"
    return None


reason = homepage_problem() or video_problem()
print(f"SITE CHECK: {'blocked (' + reason + ')' if reason else 'clear'}")
sys.exit(1 if reason else 0)
