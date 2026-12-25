"""Preview stand-in for the Spring Boot API (used only to test the UI in environments without Maven).
Serves the same endpoints and JSON shapes, reading the same tables with the SQL text from DashboardQueries.java.
Accepts the HS256 development tokens minted by the UI's DEV_AUTH_SECRET sign-in."""
import base64, hashlib, hmac, json, re, sys, datetime as dt, decimal, pathlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse, parse_qs
import psycopg
from psycopg.rows import dict_row

CONN, SECRET, JAVA = sys.argv[1], sys.argv[2].encode(), pathlib.Path(sys.argv[3])
dq = (JAVA / "stats/DashboardQueries.java").read_text()
VISIBLE = re.search(r'VISIBLE = "([^"]+)"', dq).group(1)
BLOCKS = [b.replace("%s", VISIBLE) for b in re.findall(r'"""(.*?)"""', dq, re.S)]
def block(sub): return next(b for b in BLOCKS if sub in b)

def conv(sql, lists=()):
    sql = sql.replace("%", "%%")
    for lp in lists: sql = re.sub(r"IN \(:%s\)" % lp, "= ANY(%%(%s)s)" % lp, sql)
    return re.sub(r"(?<![:\w]):([A-Za-z_]\w*)", r"%(\1)s", sql)

def q(sql, p=None, lists=()):
    with psycopg.connect(CONN, row_factory=dict_row) as c:
        return c.execute(conv(sql, lists), p or {}).fetchall()

def jsonable(o):
    if isinstance(o, decimal.Decimal): return float(o)
    if isinstance(o, (dt.date, dt.datetime)): return o.isoformat()
    raise TypeError(type(o))

def user_from(token):
    try:
        h, p, s = token.split(".")
        exp = base64.urlsafe_b64encode(hmac.new(SECRET, f"{h}.{p}".encode(), hashlib.sha256).digest()).rstrip(b"=").decode()
        if not hmac.compare_digest(exp, s): return None
        c = json.loads(base64.urlsafe_b64decode(p + "=" * (-len(p) % 4)))
    except Exception:
        return None
    roles = c.get("realm_access", {}).get("roles", [])
    row = q("""INSERT INTO app_user (subject, username, full_name, last_login_at) VALUES (:s, :u, :n, now())
               ON CONFLICT (subject) DO UPDATE SET last_login_at = now() RETURNING id, conservancy""", {"s": c["sub"], "u": c.get("preferred_username"), "n": c.get("name")})[0]
    rs = [r["code"] for r in q("SELECT code FROM app_role WHERE keycloak_role IN (:roles) UNION SELECT role_code FROM user_role WHERE user_id = :uid", {"roles": roles or ["-"], "uid": row["id"]}, ("roles",))]
    perms = [r["permission_code"] for r in q("SELECT DISTINCT permission_code FROM role_permission WHERE role_code IN (:roles)", {"roles": rs or ["-"]}, ("roles",))]
    return {"id": row["id"], "username": c.get("preferred_username"), "name": c.get("name"), "roles": sorted(rs), "perms": set(perms),
            "conservancy": row["conservancy"] or c.get("conservancy")}

def params(u, qs):
    g = lambda k: qs.get(k, [None])[0]
    cons = u["conservancy"] or (g("conservancy") or None)
    f = dt.date.fromisoformat(g("from")) if g("from") else None
    t = dt.date.fromisoformat(g("to")) if g("to") else None
    return {"cons": cons or "_all", "c": cons, "f": f.replace(day=1) if f else dt.date(1900, 1, 1), "t": t or dt.date(2999, 12, 31),
            "fy": f.year if f else 1900, "ty": t.year if t else 2999, "restricted": "data:restricted" in u["perms"], "today": dt.date.today()}

def survey_list(u, p): return q(block('AS "conservanciesReporting"\n                FROM survey s'), p)

def by_cons(p, cond):
    sql = next(b for b in re.findall(r'"""(.*?)"""', dq, re.S) if "coalesce(c.name, 'Not recorded')" in b).replace("%s", cond)
    return q(sql, p)

def overview(u, p):
    surveys = survey_list(u, p)
    bc = by_cons(p, VISIBLE)
    last = q("SELECT finished_at FROM sync_run WHERE status IN ('SUCCESS','PARTIAL') ORDER BY finished_at DESC LIMIT 1")
    return {"kpis": {"surveys": len(surveys), "activeSurveys": sum(1 for s in surveys if s["deploymentActive"]),
                     "responses": sum(s["responses"] for s in surveys), "responsesThisMonth": sum(s["thisMonth"] for s in surveys),
                     "responsesLast30Days": sum(s["last30Days"] for s in surveys),
                     "conservanciesReporting": sum(1 for c in bc if c["code"] != "_unknown"),
                     "lastSubmissionAt": max([s["lastSubmissionAt"] for s in surveys if s["lastSubmissionAt"]], default=None),
                     "lastSyncAt": last[0]["finished_at"] if last else None},
            "surveys": surveys, "monthly": q(block("AS survey, st.value::bigint AS count"), p),
            "yearly": q(block("date_part('year', st.period_start)::int AS year"), p), "byConservancy": bc, "lastSync": None}

def survey_dash(u, p, uid):
    p = {**p, "uid": uid}
    found = q(block('s.kobo_submission_count AS "koboSubmissionCount"'), p)
    if not found: return None
    s = found[0]; sid = s.pop("id"); p["sid"] = sid
    monthly = q(block("SELECT period_start AS period, value::bigint AS count"), p)
    daily = q(block("SELECT period_start AS day"), p)
    bc = by_cons(p, "s.id = :sid")
    today = dt.date.today()
    total = sum(m["count"] for m in monthly)
    defs = q(block("WHERE survey_id = :sid AND kind <> 'CATEGORY'"), p)
    rows = q(block("metric_key <> 'responses'"), p)
    metrics = []
    for d in defs:
        series = [r for r in rows if r["metric_key"] == d["key"]]
        n = sum(r["n"] for r in series)
        val = None if n == 0 else (sum(r["value"] for r in series) if d["kind"] == "SUM" else sum(r["value"] * r["n"] for r in series) / n)
        metrics.append({**d, "value": val, "n": n, "monthly": [{"period": r["period"], "value": r["value"], "n": r["n"]} for r in series]})
    cdefs = q(block("SELECT m.metric_key AS key, m.label, m.field, f.list_name, f.type"), p)
    labels = {}
    for r in q("SELECT list_name, name, label FROM survey_choice WHERE survey_id = :sid", p): labels.setdefault(r["list_name"], {})[r["name"]] = r["label"]
    counts = q(block("FROM stat_category"), p)
    cats = [{"key": d["key"], "label": d["label"], "multiple": d["type"] == "select_multiple",
             "items": [{"category": c["category"], "label": labels.get(d["list_name"], {}).get(c["category"]) or c["category"], "count": c["count"]}
                       for c in counts if c["metric_key"] == d["key"]]} for d in cdefs]
    return {"survey": s, "kpis": {"responses": total, "thisMonth": sum(m["count"] for m in monthly if m["period"] == today.replace(day=1)),
                                  "last30Days": sum(d["count"] for d in daily if d["day"] > today - dt.timedelta(days=30)),
                                  "conservanciesReporting": sum(1 for c in bc if c["code"] != "_unknown"),
                                  "lastSubmissionAt": s["lastSubmissionAt"], "targetProgress": round(total * 100 / s["target"], 1) if s["target"] else None},
            "responsesMonthly": monthly, "responsesDaily": daily, "byConservancy": bc, "metrics": metrics, "categories": cats}

def map_points(u, p, qs):
    uids = [x for x in (qs.get("surveys", [""])[0] or "").split(",") if x]
    p = {**p, "uids": uids or ["-"], "all": not uids, "limit": int(qs.get("limit", ["5000"])[0])}
    rows = q(block("primary_value"), p, ("uids",))
    exact = "data:sensitive" in u["perms"]; feats = []
    for r in rows:
        lat, lon = r["latitude"], r["longitude"]; masked = r["sensitive"] and not exact
        if masked: lat, lon = round(lat / .05) * .05, round(lon / .05) * .05
        feats.append({"type": "Feature", "geometry": {"type": "Point", "coordinates": [round(lon, 5), round(lat, 5)]},
                      "properties": {"id": r["id"], "survey": r["kobo_uid"], "surveyName": r["survey_name"], "date": str(r["event_date"]),
                                     "conservancy": r["conservancy_name"] or r["conservancy"], "label": r["primary_label"], "value": r["primary_value"], "masked": masked}})
    return {"type": "FeatureCollection", "features": feats, "truncated": len(rows) >= p["limit"]}

def submissions(u, p, uid, qs):
    page, size = int(qs.get("page", ["0"])[0]), int(qs.get("size", ["25"])[0])
    p = {**p, "uid": uid, "limit": size, "offset": page * size}
    where = block("FROM submission x JOIN survey s ON s.id = x.survey_id")
    sel = block('SELECT x.id, x.kobo_id AS "koboId"')
    total = q("SELECT count(*) AS n " + where, p)[0]["n"]
    return {"total": total, "page": page, "size": size, "items": q(sel + where + " ORDER BY x.submitted_at DESC LIMIT :limit OFFSET :offset", p)}

class H(BaseHTTPRequestHandler):
    def send(self, code, body=None):
        data = b"" if body is None else json.dumps(body, default=jsonable).encode()
        self.send_response(code); self.send_header("Content-Type", "application/json"); self.send_header("Content-Length", str(len(data))); self.end_headers()
        self.wfile.write(data)
    def handle_req(self, method):
        auth = self.headers.get("Authorization", "")
        u = user_from(auth[7:]) if auth.startswith("Bearer ") else None
        if not u: return self.send(401, {"message": "unauthorized"})
        url = urlparse(self.path); qs = parse_qs(url.query); path = url.path; p = params(u, qs)
        need = lambda perm: perm in u["perms"]
        if path == "/api/me":
            cn = q("SELECT name FROM conservancy WHERE code = :c", {"c": u["conservancy"]}) if u["conservancy"] else []
            return self.send(200, {"username": u["username"], "name": u["name"], "roles": u["roles"], "permissions": sorted(u["perms"]),
                                   "conservancy": u["conservancy"], "conservancyName": cn[0]["name"] if cn else None})
        if path == "/api/conservancies":
            return self.send(200, q("SELECT code, name FROM conservancy WHERE active AND (CAST(:c AS varchar) IS NULL OR code = :c) ORDER BY name", {"c": u["conservancy"]}))
        if path == "/api/overview" and need("overview:read"): return self.send(200, overview(u, p))
        if path == "/api/surveys" and need("survey:read"): return self.send(200, survey_list(u, p))
        m = re.match(r"/api/surveys/([^/]+)/dashboard$", path)
        if m and need("survey:read"):
            d = survey_dash(u, p, m.group(1)); return self.send(200, d) if d else self.send(404, {"message": "not found"})
        m = re.match(r"/api/surveys/([^/]+)/submissions$", path)
        if m and need("submissions:read"): return self.send(200, submissions(u, p, m.group(1), qs))
        if path == "/api/map/points" and need("map:read"): return self.send(200, map_points(u, p, qs))
        if path == "/api/sync/runs" and need("sync:run"):
            return self.send(200, {"running": False, "runs": q('SELECT id, trigger, status, started_at AS "startedAt", finished_at AS "finishedAt", surveys_synced AS "surveysSynced", submissions_fetched AS "submissionsFetched", message, started_by AS "startedBy" FROM sync_run ORDER BY id DESC LIMIT 20')})
        if path == "/api/admin/roles" and need("users:manage"):
            return self.send(200, q("""SELECT r.code, r.name, r.description, r.keycloak_role AS "keycloakRole", r.system_role AS "systemRole",
                   coalesce(array_agg(rp.permission_code ORDER BY rp.permission_code) FILTER (WHERE rp.permission_code IS NOT NULL), '{}') AS permissions
                   FROM app_role r LEFT JOIN role_permission rp ON rp.role_code = r.code GROUP BY r.code ORDER BY r.name"""))
        if path == "/api/admin/permissions" and need("users:manage"): return self.send(200, q("SELECT code, description FROM app_permission ORDER BY code"))
        if path == "/api/admin/users" and need("users:manage"):
            return self.send(200, q("""SELECT u.id, u.username, u.email, u.full_name AS "fullName", u.conservancy, u.active, u.last_login_at AS "lastLoginAt",
                   coalesce(array_agg(ur.role_code) FILTER (WHERE ur.role_code IS NOT NULL), '{}') AS roles
                   FROM app_user u LEFT JOIN user_role ur ON ur.user_id = u.id GROUP BY u.id ORDER BY u.username"""))
        if path == "/api/admin/surveys" and need("surveys:manage"):
            return self.send(200, q("""SELECT s.kobo_uid AS uid, s.name, s.form_id AS "formId", s.enabled, s.restricted, s.target_responses AS target,
                   s.deployment_active AS "deploymentActive", s.kobo_submission_count AS "koboSubmissionCount",
                   (SELECT count(*) FROM submission x WHERE x.survey_id = s.id) AS stored, s.last_synced_at AS "lastSyncedAt" FROM survey s ORDER BY s.name"""))
        return self.send(403 if path.startswith("/api/") else 404, {"message": "forbidden or unknown"})
    def do_GET(self): self.handle_req("GET")
    def do_POST(self): self.send(202, {"runId": 1})
    def do_PUT(self): self.send(204)
    def log_message(self, *a): pass

ThreadingHTTPServer(("127.0.0.1", 8080), H).serve_forever()
