"""Test harness: replays the API pipeline (schema, catalog, mapping, statistics, dashboard queries) against a real
PostgreSQL using the SQL text taken from the Java sources. Also writes JSON fixtures for previewing the UI.
Usage: python3 sql_harness.py "<conninfo>" <api_dir> <fixtures_dir>"""
import json, re, sys, random, math, uuid, datetime as dt, os, pathlib
import psycopg
from psycopg.types.json import Jsonb

conninfo, API, FIX = sys.argv[1], pathlib.Path(sys.argv[2]), pathlib.Path(sys.argv[3])
RES = API / "src/main/resources"; JAVA = API / "src/main/java/com/amilenafrica/icca"
FIX.mkdir(parents=True, exist_ok=True)

def spring_to_psycopg(sql, list_params=()):
    sql = re.sub(r"(?m)^--.*$", "", sql).replace("%", "%%")
    for lp in list_params:
        sql = re.sub(r"IN \(:%s\)" % lp, "= ANY(%%(%s)s)" % lp, sql)
    return re.sub(r"(?<![:\w]):([A-Za-z_]\w*)", r"%(\1)s", sql)

con = psycopg.connect(conninfo, autocommit=True)
cur = con.cursor()
cur.execute("DROP SCHEMA public CASCADE; CREATE SCHEMA public;")
for f in sorted((RES / "db/migration").glob("V*.sql")):
    cur.execute(f.read_text())
print("migrations ok")

# ---- metric templates parsed from MetricTemplates.java ----
mt = (JAVA / "sync/MetricTemplates.java").read_text()
templates = {}
for m in re.finditer(r'Map\.entry\("(\w+)", List\.of\((.*?)\)\)(?=,\s*\n\s*Map\.entry|\s*\n\s*\);)', mt, re.S):
    items = []
    for call in re.finditer(r'(sum|avg|cat)\(((?:"[^"]*"|[^)"])*)\)|new Metric\(((?:"[^"]*"|[^)"])*)\)', m.group(2)):
        args = [a.strip().strip('"') for a in re.findall(r'"[^"]*"|null', call.group(2) or call.group(3))]
        if call.group(1) == "cat": items.append((args[0].replace(".", "_"), args[1], args[0], "CATEGORY", None))
        elif call.group(1) == "sum": items.append((args[0], args[1], args[0], "SUM", args[2]))
        elif call.group(1) == "avg": items.append((args[0], args[1], args[0], "AVG", args[2]))
        else: items.append((args[0], args[1], args[2], args[3], None if args[4] == "null" else args[4]))
    templates[m.group(1)] = items
print("templates:", {k: len(v) for k, v in templates.items()})
assert len(templates) == 11

# ---- catalog (mirrors SurveyCatalog) ----
assets = json.load(open(RES / "mock/kobo-assets.json"))
surveys = {}
for a in assets:
    fid = a["content"]["settings"]["form_id"]
    cur.execute("INSERT INTO survey (kobo_uid, name, form_id, deployment_active, restricted) VALUES (%s,%s,%s,true,%s) RETURNING id",
                (a["uid"], a["name"], fid, fid == "icca_security_incident"))
    sid = cur.fetchone()[0]; surveys[a["uid"]] = (sid, a)
    seen, pos = set(), 0
    for r in a["content"]["survey"]:
        t, n = r.get("type", ""), r.get("name")
        if not n or t.startswith("end_") or t == "begin_group" or n in seen: continue
        seen.add(n)
        cur.execute("INSERT INTO survey_field (survey_id,name,xpath,type,label,list_name,position) VALUES (%s,%s,%s,%s,%s,%s,%s)",
                    (sid, n, r.get("$xpath", n), t, (r.get("label") or [None])[0], r.get("select_from_list_name"), pos)); pos += 1
    seenc = set()
    for c in a["content"]["choices"]:
        k = (c["list_name"], c["name"])
        if k in seenc: continue
        seenc.add(k)
        cur.execute("INSERT INTO survey_choice (survey_id,list_name,name,label) VALUES (%s,%s,%s,%s)", (sid, c["list_name"], c["name"], c["label"][0]))
    for i, (key, label, field, kind, unit) in enumerate(templates[fid]):
        cur.execute("INSERT INTO survey_metric (survey_id,metric_key,label,field,kind,unit,sort_order) VALUES (%s,%s,%s,%s,%s,%s,%s)",
                    (sid, key, label, field, kind, unit, i))

# check every template field exists in its form
for uid, (sid, a) in surveys.items():
    fid = a["content"]["settings"]["form_id"]
    names = {r.get("name") for r in a["content"]["survey"]}
    for key, label, field, kind, unit in templates[fid]:
        assert field.split(".")[-1] in names, (fid, field)
print("all metric fields exist in their forms")

# ---- synthetic submissions (simplified MockKoboClient + SubmissionMapper flattening) ----
CENT = {"con01": (1.05, 38.45), "con02": (1.25, 38.70), "con03": (0.53, 38.52), "con04": (0.33, 38.20), "con05": (0.55, 37.55),
        "con06": (0.75, 37.65), "con07": (0.62, 37.78), "con08": (0.45, 37.95), "con09": (0.85, 37.42), "con10": (0.68, 37.22),
        "con11": (0.60, 37.12), "con12": (0.92, 39.05)}
today = dt.date(2026, 12, 25); start = dt.date(2025, 1, 1)
def gen_value(r, choices, rnd, date, cons, vals):
    t, n = r.get("type"), r.get("name"); lst = choices.get(r.get("select_from_list_name"), [])
    if t == "select_one":
        if n == "conservancy": return cons
        if n in ("year",) or n.endswith("_year"): return str(date.year)
        return lst[min(len(lst) - 1, int(abs(rnd.gauss(0, 1)) * len(lst) / 2.5))] if lst else None
    if t == "select_multiple": return " ".join(sorted(set(rnd.choice(lst) for _ in range(1 + rnd.randint(0, 1))))) if lst else None
    if t == "integer": return str(rnd.randint(0, 13 if n.startswith(("p_", "w_")) else 24))
    if t == "decimal": return str(round(rnd.random() * (200000 if "cost" in n else 40), 2))
    if t in ("date", "today"): return date.isoformat()
    if t == "dateTime": return date.isoformat() + "T09:00:00.000+03:00"
    if t == "geopoint": la, lo = CENT[cons]; return f"{la + rnd.gauss(0, .06):.6f} {lo + rnd.gauss(0, .06):.6f} 1200 5"
    if t == "calculate":
        expr = r.get("calculation", "")
        if n == "n_total": return str(int(vals.get("n_adult", 0) or 0) + int(vals.get("n_young", 0) or 0))
        if n in ("score_pct", "pct_women_board", "area_ha", "tlu", "establishment_pct") or n.startswith("pct_"): return str(round(rnd.random() * 90, 1))
        if n == "has_benefit": return rnd.choice(["0", "1"])
        if n == "sensitive": return rnd.choice(["yes", "no", "no", "no"])
        refs = re.findall(r"\$\{(\w+)\}", expr)
        if refs and re.sub(r"\$\{\w+\}|[\s+]", "", expr) == "":
            return str(sum(float(vals.get(x) or 0) for x in refs))
    return None

total = 0
for uid, (sid, a) in surveys.items():
    rnd = random.Random(uid); rows = a["content"]["survey"]
    choices = {}
    for c in a["content"]["choices"]: choices.setdefault(c["list_name"], []).append(c["name"])
    n = {"icca_sed_annual": 24, "icca_governance_scorecard": 24}.get(a["content"]["settings"]["form_id"], 200)
    for i in range(n):
        date = start + dt.timedelta(days=int(math.sqrt(rnd.random()) * (today - start).days))
        cons = sorted(CENT)[min(11, int(abs(rnd.gauss(0, 4.5))))]
        flat, vals, stack = {}, {}, []
        for r in rows:
            t = r.get("type")
            if t == "begin_repeat": stack.append([]); continue
            if t == "end_repeat":
                items = stack.pop(); flat["results" if "results" in r.get("$xpath", "results") else "rep"] = items; continue
            v = gen_value(r, choices, rnd, date, cons, vals)
            if v is None: continue
            vals[r["name"]] = v
            if stack: stack[-1].append({r["name"]: v}) if not stack[-1] or r["name"] in stack[-1][-1] else stack[-1][-1].update({r["name"]: v})
            else: flat[r["name"]] = v
        # repeat 'results' in activity report: build 1-3 complete items
        if "results" in flat:
            flat["results"] = [{"r_goal": rnd.choice(["g1", "g2", "g3", "g4", "g5"]), "r_value": str(rnd.randint(1, 20))} for _ in range(rnd.randint(1, 3))]
        gp = flat.get("gps"); lat = lon = None
        if gp: lat, lon = map(float, gp.split()[:2])
        ev = next((flat[k][:10] for k in ["start_date", "incident_date", "visit_date", "obs_time", "assess_date", "report_date", "date", "today", "start"] if k in flat), date.isoformat())
        cur.execute("""INSERT INTO submission (survey_id,kobo_id,uuid,submitted_at,event_date,submitted_by,conservancy,ward,subcounty,latitude,longitude,sensitive,data)
                       VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)""",
                    (sid, 100000 + i, str(uuid.uuid4()), dt.datetime.combine(date, dt.time(10)) + dt.timedelta(days=rnd.randint(0, 2)), ev,
                     f"enumerator{rnd.randint(1, 8)}", flat.get("conservancy"), flat.get("ward"), flat.get("subcounty"), lat, lon,
                     flat.get("sensitive") == "yes" or flat.get("obs_type") == "carcass", Jsonb(flat)))
        total += 1
print("submissions:", total)

# ---- statistics (StatsService) ----
sqls = {k: spring_to_psycopg((RES / f"sql/stats/{k}.sql").read_text()) for k in ["responses", "numeric", "category", "category_repeat"]}
for uid, (sid, a) in surveys.items():
    cur.execute(sqls["responses"], {"sid": sid})
    cur.execute("SELECT metric_key, field, kind FROM survey_metric WHERE survey_id=%s ORDER BY sort_order", (sid,))
    for key, field, kind in cur.fetchall():
        p = {"sid": sid, "key": key, "kind": kind}
        if kind == "CATEGORY":
            if "." in field: cur.execute(sqls["category_repeat"], {**p, "repeat": field.split(".")[0], "field": field.split(".")[1]})
            else: cur.execute(sqls["category"], {**p, "field": field})
        else: cur.execute(sqls["numeric"], {**p, "field": field})
cur.execute("SELECT period_type, count(*) FROM stat_period GROUP BY 1 ORDER BY 1"); print("stat_period:", cur.fetchall())
cur.execute("SELECT count(*), count(DISTINCT metric_key) FROM stat_category"); print("stat_category rows/metrics:", cur.fetchone())
cur.execute("""SELECT m.metric_key FROM survey_metric m WHERE m.kind='CATEGORY'
               AND NOT EXISTS (SELECT 1 FROM stat_category c WHERE c.survey_id=m.survey_id AND c.metric_key=m.metric_key)""")
print("category metrics with no data:", [r[0] for r in cur.fetchall()])
cur.execute("""SELECT m.metric_key FROM survey_metric m WHERE m.kind<>'CATEGORY'
               AND NOT EXISTS (SELECT 1 FROM stat_period c WHERE c.survey_id=m.survey_id AND c.metric_key=m.metric_key)""")
print("numeric metrics with no data:", [r[0] for r in cur.fetchall()])
# consistency: ALL responses == count(*)
cur.execute("""SELECT bool_and(p.value = (SELECT count(*) FROM submission s WHERE s.survey_id = p.survey_id))
               FROM stat_period p WHERE metric_key='responses' AND period_type='ALL' AND conservancy='_all'"""); print("ALL totals match:", cur.fetchone()[0])
cur.execute("""SELECT bool_and(t.total = a.value) FROM (SELECT survey_id, sum(value) total FROM stat_period WHERE metric_key='responses' AND period_type='MONTH' AND conservancy='_all' GROUP BY 1) t
               JOIN stat_period a ON a.survey_id=t.survey_id AND a.metric_key='responses' AND a.period_type='ALL' AND a.conservancy='_all'"""); print("MONTH sums match ALL:", cur.fetchone()[0])

# ---- dashboard queries: SQL text blocks from DashboardQueries.java ----
dq = (JAVA / "stats/DashboardQueries.java").read_text()
VISIBLE = re.search(r'VISIBLE = "([^"]+)"', dq).group(1)
blocks = re.findall(r'"""(.*?)"""', dq, re.S)
print("dashboard SQL blocks:", len(blocks))
base = {"cons": "_all", "f": dt.date(1900, 1, 1), "t": dt.date(2999, 12, 31), "fy": 1900, "ty": 2999, "restricted": False,
        "today": today, "uid": list(surveys)[0], "sid": list(surveys.values())[0][0], "limit": 50, "offset": 0, "c": None,
        "uids": ["-"], "all": True}
where_frag = next(b for b in blocks if b.lstrip().startswith("FROM submission x")).replace("%s", VISIBLE)
for i, b in enumerate(blocks):
    sql = b.replace("%s", VISIBLE) if "%s" in b else b
    if sql.lstrip().startswith("FROM"): sql = "SELECT count(*) " + sql          # submissions 'where' fragment
    elif "FROM" not in sql: sql = sql + where_frag + " ORDER BY x.submitted_at DESC LIMIT :limit OFFSET :offset"
    q = spring_to_psycopg(sql, list_params=("uids",))
    for cons in ("_all", "con05"):
        cur.execute(q, {**base, "cons": cons, "c": None if cons == "_all" else cons})
        cur.fetchall()
print("all dashboard queries executed for all-conservancy and scoped filters")

# ---- other SQL in controllers / services ----
for f in ["web/AdminController.java", "web/SyncController.java", "web/DashboardController.java", "rbac/RbacService.java", "sync/SurveyCatalog.java", "sync/SyncService.java"]:
    src = (JAVA / f).read_text()
    for b in re.findall(r'"""(.*?)"""', src, re.S):
        if not re.match(r"\s*(SELECT|INSERT|UPDATE|DELETE)", b): continue
        q = spring_to_psycopg(b, list_params=("roles",))
        q = q.replace("?", "NULL")
        p = {"id": 1, "sid": 1, "uid": "x", "sub": "test-sub", "username": "u", "name": "n", "email": "e", "roles": ["icca-admin"],
             "limit": 5, "c": None, "a": None, "e": None, "r": None, "t": None, "clear": False, "formId": "f", "modified": None,
             "restricted": False, "count": 1, "active": True, "key": "k", "label": "l", "field": "f", "kind": "SUM", "unit": None, "ord": 0,
             "code": "X", "d": None, "kc": None, "s": "SUCCESS", "n": 0, "f": 0, "m": None, "by": "x", "list": "l", "xpath": "x",
             "type": "text", "pos": 0}
        try:
            with con.transaction():
                cur.execute(q, p)
                raise psycopg.Rollback()
        except psycopg.Rollback:
            pass
        except psycopg.errors.IntegrityError:
            pass
        except psycopg.errors.DataError as e:
            print("  (param type only) ", f, e.diag.message_primary, "|", " ".join(b.split())[:90])
        except psycopg.Error as e:
            if "violates foreign key" in str(e) or "violates check" in str(e): continue
            print("SQL ERROR in", f, ":", e.diag.message_primary, "\n", b[:200]); raise
print("controller/service SQL ok")

# ---- RBAC: provision a user and resolve permissions like RbacService ----
cur.execute(spring_to_psycopg("""INSERT INTO app_user (subject, username, full_name, email, last_login_at) VALUES (:sub, :username, :name, :email, now())
    ON CONFLICT (subject) DO UPDATE SET username = EXCLUDED.username RETURNING id, active, conservancy"""), {"sub": "s1", "username": "mgr", "name": "M", "email": None})
uid_ = cur.fetchone()[0]
cur.execute(spring_to_psycopg("SELECT code FROM app_role WHERE keycloak_role IN (:roles) UNION SELECT role_code FROM user_role WHERE user_id = :uid", ("roles",)),
            {"roles": ["conservancy-manager", "offline_access"], "uid": uid_})
roles = [r[0] for r in cur.fetchall()]
cur.execute(spring_to_psycopg("SELECT DISTINCT permission_code FROM role_permission WHERE role_code IN (:roles)", ("roles",)), {"roles": roles})
print("conservancy-manager ->", roles, sorted(r[0] for r in cur.fetchall()))
print("HARNESS OK")
