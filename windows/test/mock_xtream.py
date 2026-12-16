"""A tiny fake Xtream Codes server for CI screenshots of ATV for Windows.

Usage: python mock_xtream.py <port> <video file>
Every stream (live, movie, episode) plays <video file>. Any username/password logs in.
"""
import base64, json, sys, time
from http.server import ThreadingHTTPServer, BaseHTTPRequestHandler
from urllib.parse import urlparse, parse_qs

PORT = int(sys.argv[1])
VIDEO = sys.argv[2]
NOW = int(time.time())

LIVE_CATS = [("1", "UK | Entertainment"), ("2", "US | Sports"), ("3", "CA | News"), ("4", "Movies 24/7")]
NAMES = {
    "1": ["BBC One HD", "BBC Two HD", "ITV 1 HD", "Channel 4 HD", "Sky Atlantic", "Dave"],
    "2": ["ESPN HD", "ESPN 2", "TSN 1", "Sportsnet ONE", "NFL Network", "NBA TV", "NHL Network"],
    "3": ["CBC News", "CTV News", "CNN", "Sky News"],
    "4": ["Action Movies", "Comedy Movies", "Classic Movies"],
}
CHANNELS = []
n = 1
for cid, names in NAMES.items():
    for name in names:
        CHANNELS.append({"num": n, "name": name, "stream_type": "live", "stream_id": 100 + n, "stream_icon": "",
                         "epg_channel_id": f"ch{n}", "category_id": cid, "tv_archive": 0})
        n += 1

SHOWS = ["Morning Live", "The Big Match", "Evening News", "Late Night Talk", "Documentary: Oceans", "Film: The Long Road",
         "Hockey Night", "Weather", "Quiz Show", "Cooking Today"]

def b64(s): return base64.b64encode(s.encode()).decode()

def epg(stream_id, count):
    start = NOW - NOW % 1800 - 1800
    out = []
    for i in range(count):
        s = start + i * 1800 * (1 + (int(stream_id) + i) % 3)
        e = s + 1800 * (1 + (int(stream_id) + i) % 3)
        out.append({"id": str(i), "title": b64(SHOWS[(int(stream_id) + i) % len(SHOWS)]), "description": b64("A test programme."),
                    "start_timestamp": str(s), "stop_timestamp": str(e), "start": "", "end": ""})
    return out

VOD_CATS = [("10", "New Releases"), ("11", "Action"), ("12", "Comedy")]
MOVIES = [{"stream_id": 500 + i, "name": f"Test Movie {i + 1} ({2018 + i % 7})", "stream_icon": "", "category_id": VOD_CATS[i % 3][0],
           "rating": str(5 + i % 5), "container_extension": "ts", "added": str(NOW - i * 86400)} for i in range(18)]
SERIES_CATS = [("20", "Drama"), ("21", "Comedy")]
SERIES = [{"series_id": 700 + i, "name": f"Test Series {i + 1}", "cover": "", "category_id": SERIES_CATS[i % 2][0],
           "plot": "A test series.", "rating": "7", "last_modified": str(NOW - i * 3600)} for i in range(10)]

def api(q):
    a = q.get("action", [""])[0]
    if a == "":
        return {"user_info": {"auth": 1, "status": "Active", "exp_date": str(NOW + 90 * 86400), "max_connections": "4"},
                "server_info": {"timestamp_now": NOW}}
    if a == "get_live_categories": return [{"category_id": c, "category_name": n} for c, n in LIVE_CATS]
    if a == "get_vod_categories": return [{"category_id": c, "category_name": n} for c, n in VOD_CATS]
    if a == "get_series_categories": return [{"category_id": c, "category_name": n} for c, n in SERIES_CATS]
    if a == "get_live_streams": return CHANNELS
    if a == "get_vod_streams": return MOVIES
    if a == "get_series": return SERIES
    if a == "get_short_epg": return {"epg_listings": epg(q.get("stream_id", ["0"])[0], int(q.get("limit", ["4"])[0]))}
    if a == "get_simple_data_table": return {"epg_listings": epg(q.get("stream_id", ["0"])[0], 16)}
    if a == "get_vod_info": return {"info": {"plot": "A test movie.", "genre": "Test", "duration": "01:30:00"}}
    if a == "get_series_info":
        eps = {"1": [{"id": str(900 + e), "title": f"Episode {e + 1}", "episode_num": e + 1, "season": 1,
                      "container_extension": "ts", "info": {"plot": "Test.", "duration_secs": 1800}} for e in range(6)]}
        return {"info": {"plot": "A test series.", "genre": "Drama"}, "episodes": eps, "seasons": []}
    return []

class H(BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def do_GET(self):
        u = urlparse(self.path)
        if u.path.endswith("player_api.php"):
            body = json.dumps(api(parse_qs(u.query))).encode()
            self.send_response(200); self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body))); self.end_headers(); self.wfile.write(body)
            return
        if u.path.startswith(("/live/", "/movie/", "/series/")):
            with open(VIDEO, "rb") as f: data = f.read()
            self.send_response(200); self.send_header("Content-Type", "video/mp2t")
            self.send_header("Content-Length", str(len(data))); self.end_headers()
            try: self.wfile.write(data)
            except Exception: pass
            return
        self.send_response(404); self.end_headers()

ThreadingHTTPServer(("127.0.0.1", PORT), H).serve_forever()
