#!/usr/bin/env python3
"""End-to-end check of the IBus engine through a private ibus-daemon.

Run it with `crates/ibus/tests/run-ibus-harness.sh`, which starts ibus-daemon
on its own D-Bus session with only the Sweet IME component, so the desktop's
input method is not touched.
"""

import sys
import time

import gi

gi.require_version("IBus", "1.0")
from gi.repository import GLib, IBus  # noqa: E402

IBus.init()

KEYSYMS = {
    " ": IBus.KEY_space,
    "space": IBus.KEY_space,
    "Return": IBus.KEY_Return,
    "Escape": IBus.KEY_Escape,
    "BackSpace": IBus.KEY_BackSpace,
    "Tab": IBus.KEY_Tab,
    "F7": IBus.KEY_F7,
    "Zenkaku_Hankaku": IBus.KEY_Zenkaku_Hankaku,
    "Left": IBus.KEY_Left,
}


def pump(seconds=0.05):
    end = time.time() + seconds
    ctx = GLib.MainContext.default()
    while time.time() < end:
        while ctx.pending():
            ctx.iteration(False)
        time.sleep(0.005)


bus = None
for _ in range(100):
    bus = IBus.Bus()
    if bus.is_connected():
        break
    time.sleep(0.1)
else:
    sys.exit("ibus-daemon did not start")

# Select the engine through the daemon, as desktop input switchers do.
# IBus 1.5.34 can leave a headless client on the dummy engine when it
# requests the engine directly on its input context.
if not bus.set_global_engine("sweetime"):
    sys.exit("could not select the installed Sweet IME engine")

ic = bus.create_input_context("sweet-harness")
if ic is None:
    sys.exit("could not create an input context")

state = {"commit": "", "preedit": "", "candidates": [], "cursor": -1, "aux": ""}


def on_commit(_ic, text):
    state["commit"] += text.get_text()


def on_preedit(_ic, text, _cursor, visible, *_mode):
    state["preedit"] = text.get_text() if visible else ""


def on_hide_preedit(_ic):
    state["preedit"] = ""


def on_table(_ic, table, visible):
    if not visible:
        state["candidates"], state["cursor"] = [], -1
        return
    state["candidates"] = [table.get_candidate(i).get_text() for i in range(table.get_number_of_candidates())]
    state["cursor"] = table.get_cursor_pos() if table.is_cursor_visible() else -1


def on_hide_table(_ic):
    state["candidates"], state["cursor"] = [], -1


def on_aux(_ic, text, visible):
    state["aux"] = text.get_text() if visible else ""


def on_hide_aux(_ic):
    state["aux"] = ""


ic.connect("commit-text", on_commit)
ic.connect("update-preedit-text", on_preedit)
ic.connect("hide-preedit-text", on_hide_preedit)
ic.connect("update-lookup-table", on_table)
ic.connect("hide-lookup-table", on_hide_table)
ic.connect("update-auxiliary-text", on_aux)
ic.connect("hide-auxiliary-text", on_hide_aux)

ic.set_capabilities(IBus.Capabilite.PREEDIT_TEXT | IBus.Capabilite.AUXILIARY_TEXT
                    | IBus.Capabilite.LOOKUP_TABLE | IBus.Capabilite.FOCUS)
ic.focus_in()
pump(0.5)


def key_event(name, mods=0, released=False):
    sym = KEYSYMS.get(name, ord(name[0]) if len(name) == 1 else None)
    if released:
        mods |= IBus.ModifierType.RELEASE_MASK
    return bool(ic.process_key_event(sym, 0, mods))


def key(name, mods=0):
    eaten = key_event(name, mods)
    key_event(name, mods, released=True)
    pump()
    return eaten


def type_str(text):
    for ch in text:
        key(ch, IBus.ModifierType.SHIFT_MASK if ch.isupper() else 0)


def clear():
    state.update(commit="", preedit="", candidates=[], cursor=-1, aux="")


failures = 0


def check(name, got, want):
    global failures
    ok = got == want
    failures += not ok
    print(f"{'ok  ' if ok else 'FAIL'} {name}: {got!r}" + ("" if ok else f" (want {want!r})"))


engine = ic.get_engine()
check("engine", engine.get_name() if engine else None, "sweetime")

type_str("kyouhaiitenkidesune")
check("live preedit", state["preedit"], "今日はいい天気ですね")
key("Return")
check("commit live conversion", state["commit"], "今日はいい天気ですね")
check("preedit cleared", state["preedit"], "")

clear()
type_str("kisha")
key("space")
key("space")
check("candidate list shown", len(state["candidates"]) > 1, True)
check("second candidate selected", state["cursor"], 1)
check("footer", state["aux"].startswith("2 / "), True)
picked = state["candidates"][1] if len(state["candidates"]) > 1 else ""
key("Return")
check("commit chosen candidate", state["commit"], picked)

clear()
type_str("arigat")
check("suggestions shown", "ありがとう" in state["candidates"], True)
check("suggestions not selected", state["cursor"], -1)
key("Tab")
key("Return")
check("commit suggestion", state["commit"].startswith("ありがとう"), True)

clear()
type_str("ko-hi-")
key("F7")
key("Return")
check("katakana (F7)", state["commit"], "コーヒー")

clear()
type_str("kana")
key("Escape")
key("Escape")
check("escape cancels", (state["preedit"], state["commit"]), ("", ""))

clear()
type_str("hoge:smile:")
key("space")
key("Return")
check("emoji shortcode", state["commit"].endswith("😄"), True)

clear()
check("zenkaku/hankaku turns off", key("Zenkaku_Hankaku"), True)
check("off passes keys through", key("a"), False)
key("Zenkaku_Hankaku")
type_str("kana")
key("Return")
check("on again", state["commit"], "かな")

clear()
key("T", IBus.ModifierType.SHIFT_MASK)
type_str("est")
key("space")
check("shift starts English", state["commit"], "Test ")

clear()
type_str("kana")
ic.focus_out()
pump(0.2)
ic.focus_in()
pump(0.2)
check("focus out commits the composition", (state["commit"], state["preedit"]), ("かな", ""))

clear()
type_str("kana")
shown = state["preedit"]
eaten = key("Left", IBus.ModifierType.CONTROL_MASK)
check("ctrl+left goes to the app", eaten, False)
check("a key left to the app commits the composition first", (state["commit"], state["preedit"]), (shown, ""))

clear()
type_str("nihon")
shown = state["preedit"]
ic.reset()
pump(0.2)
check("reset commits the shown text once", (state["commit"], state["preedit"]), (shown, ""))
key("a")
key("Return")
check("nothing left after reset", state["commit"], shown + "あ")

sys.exit(1 if failures else 0)
