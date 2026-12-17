"""Exercise the live inspector against a real Chromium CSS engine. Pass a browser executable as argv[1]."""
import json
from pathlib import Path
import sys
from playwright.sync_api import sync_playwright

def check(browser):
    page = browser.new_page(viewport=dict(width=500, height=300), device_scale_factor=2)
    page.set_content("""
    <style>
    button {display:block; width:120px;height:48px; background:#fffdf5;
            border:1px solid #a6ae95; border-radius:8px 8px 0 0;
            box-shadow:0 -3px 6px #35442612, inset 0 3px #779567;
            transition:color 160ms ease-in, transform 250ms cubic-bezier(.32,.72,0,1) 50ms}
    #gradient {background:linear-gradient(90deg, red 0%, lime 42%, blue 100%);background-origin:border-box}
    #inset {border:8px solid black; background:linear-gradient(red 50%, blue 50%)}
    #partial {border-bottom:none; background:repeating-linear-gradient(red,blue)}
    </style>
    <button id="paper">One</button><button id="gradient">Two</button><button id="partial">Three</button><button id="inset">Four</button>
    """)
    page.evaluate(Path(__file__).with_name("live_inspector.js").read_text(encoding="utf8"))
    for key in ("paper", "gradient", "partial", "inset"):
        page.locator("#"+key).click(modifiers=["Alt"])
    api = "window[Symbol.for('atomlib.draft-inspector')]"
    rows = page.evaluate(api+".recipes()")
    sheet, gradient, partial, inset = rows
    assert inset["surface"] is None and "gradient origin" in inset["warnings"][0]
    assert sheet["name"] == "paper" and not sheet["warnings"], sheet
    assert "new Solid(0xfffffdf5)" in sheet["surface"]
    assert "new Border(1f,0xffa6ae95)" in sheet["surface"]
    assert "new Corners(8f,8f,0f,0f)" in sheet["surface"]
    assert "new Shadow(0f,-3f,6f,0f,0x12354426,false)" in sheet["surface"]
    assert "new Shadow(0f,3f,0f,0f,0xff779567,true)" in sheet["surface"]
    assert sheet["transitions"][1] == dict(property="transform", duration="0.25s", delay="0.05s",
                                           curve="new CubicBezier(0.32,0.72,0,1)")
    assert "new Stop(0.42f,0xff00ff00)" in gradient["surface"]
    assert not partial["surface"] and not partial["parts"]["border"] and len(partial["warnings"]) >= 2
    assert page.evaluate(api+".snapshot()")["paper"][0][2:] == [240,96]
    page.keyboard.press("Escape")
    assert not page.evaluate("!!"+api)
    return rows

if __name__ == "__main__":
    with sync_playwright() as p:
        browser = p.chromium.launch(executable_path=sys.argv[1])
        print(json.dumps(check(browser), indent=2))
        browser.close()
