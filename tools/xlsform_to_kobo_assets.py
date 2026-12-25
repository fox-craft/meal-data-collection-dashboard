"""Convert ICCA XLSForms into KoboToolbox-like asset JSON (content.survey / content.choices / settings).
Used only for the API's mock mode so the platform can be demonstrated without a Kobo server."""
import sys, json, glob, os, hashlib
import openpyxl

def rows(ws):
    hdr = [c.value for c in ws[1]]
    for r in ws.iter_rows(min_row=2, values_only=True):
        if any(v not in (None, "") for v in r):
            yield {h: v for h, v in zip(hdr, r) if h}

assets = []
for path in sorted(glob.glob(sys.argv[1] + "/*.xlsx")):
    wb = openpyxl.load_workbook(path)
    settings = next(rows(wb["settings"]))
    stack, survey = [], []
    for r in rows(wb["survey"]):
        t = str(r.get("type", "")).strip()
        name = r.get("name")
        if t in ("end_group", "end_repeat"):
            stack.pop(); survey.append({"type": t}); continue
        parts = t.split(" ")
        item = {"type": parts[0], "name": name, "$xpath": "/".join(stack + [name])}
        if r.get("label"): item["label"] = [str(r["label"])]
        if len(parts) > 1: item["select_from_list_name"] = parts[1]
        if r.get("calculation"): item["calculation"] = str(r["calculation"])
        survey.append(item)
        if t in ("begin_group", "begin_repeat"): stack.append(name)
    choices = [{"list_name": c["list_name"], "name": str(c["name"]), "label": [str(c.get("label", c["name"]))]}
               for c in rows(wb["choices"])]
    fid = settings["form_id"]
    uid = "a" + hashlib.md5(fid.encode()).hexdigest()[:21]
    assets.append({"uid": uid, "name": settings["form_title"], "asset_type": "survey",
                   "deployment__active": True,
                   "content": {"survey": survey, "choices": choices,
                               "settings": {"form_id": fid, "id_string": fid, "form_title": settings["form_title"]}}})
json.dump(assets, open(sys.argv[2], "w"), indent=1)
print(len(assets), "assets")
