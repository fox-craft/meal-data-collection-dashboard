import sys, asyncio
from playwright.async_api import async_playwright
OUT = sys.argv[1]
async def main():
    async with async_playwright() as p:
        b = await p.chromium.launch(executable_path="/usr/bin/google-chrome", args=["--no-sandbox"])
        async def session(role, cons=None):
            ctx = await b.new_context(viewport={"width": 1440, "height": 1000})
            pg = await ctx.new_page()
            errors = []
            pg.on("console", lambda m: errors.append(m.text) if m.type == "error" else None)
            pg.on("pageerror", lambda e: errors.append(str(e)))
            await pg.goto("http://localhost:3000/signin")
            await pg.select_option("select", role)
            if cons: await pg.fill("input[type=text]", cons)
            await pg.click("text=Continue as")
            await pg.wait_for_url("http://localhost:3000/", timeout=30000)
            return ctx, pg, errors
        ctx, pg, errors = await session("icca-admin")
        async def shot(url, name, wait="svg.recharts-surface", full=True):
            await pg.goto(url); 
            try: await pg.wait_for_selector(wait, timeout=25000)
            except Exception: pass
            await pg.wait_for_timeout(1800)
            await pg.screenshot(path=f"{OUT}/{name}.png", full_page=full)
        await shot("http://localhost:3000/", "01_overview")
        await pg.goto("http://localhost:3000/surveys"); await pg.wait_for_selector("a.card", timeout=20000)
        await pg.screenshot(path=f"{OUT}/02_surveys.png", full_page=True)
        href = await pg.locator("a.card", has_text="Activity").first.get_attribute("href")
        await shot("http://localhost:3000" + href, "03_survey_activity")
        href2 = await pg.locator("a.card", has_text="Human-Wildlife").first.get_attribute("href") if await pg.locator("a.card", has_text="Human-Wildlife").count() else None
        await pg.goto("http://localhost:3000/surveys")
        href2 = await pg.locator("a.card", has_text="Human-Wildlife").first.get_attribute("href")
        await shot("http://localhost:3000" + href2 + "?preset=this-year", "04_survey_hwc_this_year")
        await shot("http://localhost:3000/map", "05_map", wait="canvas", full=False)
        await shot("http://localhost:3000/admin/roles", "06_roles", wait="table")
        await shot("http://localhost:3000/admin/sync", "07_sync", wait="table")
        await shot("http://localhost:3000/admin/users", "08_users", wait="table")
        print("admin console errors:", [e for e in errors if "Failed to load resource" not in e][:8])
        await ctx.close()
        ctx, pg, errors = await session("conservancy-manager", "con05")
        await shot("http://localhost:3000/", "09_scoped_overview")
        print("scoped nav:", await pg.locator(".sidebar .navlink").all_inner_texts())
        print("scoped console errors:", [e for e in errors if "Failed to load resource" not in e][:8])
        await b.close()
asyncio.run(main())
