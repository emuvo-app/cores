#!/usr/bin/env python3
# MIT, Emuvo 2026-11-22. Leaves Dolphin's own Android UI out of Emuvo's Dolphin module
# (docs/review-fixes.md 1.1 / 4): run by place-cores.sh on the placed engine (core_dolphin/src/dolphin).
#  1. EmulationActivity / EmulationFragment and their two layouts are replaced by Emuvo's
#     trimmed versions (tools/cores/dolphin/ui, "Modified by Emuvo"): the game, the window, the
#     settings and the controller input; no Dolphin menus, dialogs or on-screen controls.
#  2. NativeLibrary: Dolphin's AlertMessage fallback goes (Emuvo's dialog answers, MbBridge).
#  3. Every Kotlin / Java file that nothing kept refers to is deleted: kept are Emuvo's own
#     classes (src/mb), NativeLibrary, the two replaced classes, the classes Dolphin's native code
#     uses by name (JNI), and whatever those refer to (by name, conservatively).
#  4. Layouts and menus that nothing kept refers to are deleted.
# Usage: trim-ui.py <placed dolphin dir (src/dolphin)> <src/mb dir> <ui dir>
import os
import re
import shutil
import sys

dol, mb, ui = sys.argv[1:4]
java = os.path.join(dol, "java")
pkg_dir = os.path.join(java, "org", "dolphinemu", "dolphinemu")
res = os.path.join(dol, "res")

# 1. Emuvo's trimmed screen
shutil.copy(os.path.join(ui, "EmulationActivity.kt"), os.path.join(pkg_dir, "activities", "EmulationActivity.kt"))
shutil.copy(os.path.join(ui, "EmulationFragment.kt"), os.path.join(pkg_dir, "fragments", "EmulationFragment.kt"))
for f in os.listdir(os.path.join(ui, "layout")):
    shutil.copy(os.path.join(ui, "layout", f), os.path.join(res, "layout", f))
    # the variants of the same layout (land, port, notouch, ...) would bring Dolphin's UI back
    for d in os.listdir(res):
        if d.startswith("layout-") and os.path.exists(os.path.join(res, d, f)):
            os.remove(os.path.join(res, d, f))

# 2. NativeLibrary without Dolphin's alert window
nl = os.path.join(pkg_dir, "NativeLibrary.kt")
s = open(nl, encoding="utf-8").read()
s2 = re.sub(r"(if \(!MbBridge\.showAlert\(caption, text, yesNo\)\)[^\n]*\n)\s*AlertMessage\.newInstance\(caption, text, yesNo, isWarning\)\s*\n\s*\.show\(fragmentManager, \"AlertMessage\"\)",
            r"\1                        NotifyAlertMessageLock() // Modified by Emuvo, 2026-11-22: no Dolphin alert window",
            s)
s2 = s2.replace("result = if (MbBridge.alertHandled()) MbBridge.alertResult() else AlertMessage.getAlertResult()",
                "result = MbBridge.alertHandled() && MbBridge.alertResult() // Modified by Emuvo, 2026-11-22")
s2 = s2.replace("import org.dolphinemu.dolphinemu.dialogs.AlertMessage\n", "")
if "AlertMessage.newInstance" in s2 or "AlertMessage.getAlertResult" in s2:
    print("WARNING: NativeLibrary still uses AlertMessage (Dolphin changed)", file=sys.stderr)
open(nl, "w", encoding="utf-8").write(s2)

def remove_fun(path, name):
    """Deletes a Kotlin member / top-level function (with its annotations) from a file."""
    t = open(path, encoding="utf-8").read()
    m = re.search(r"\n((?:[ \t]*@\w+(?:\([^)]*\))?[ \t]*\n)*)[ \t]*(?:(?:private|internal|public)\s+)?fun\s+" + name + r"\s*\(", t)
    if not m:
        print("WARNING: no function %s in %s" % (name, path), file=sys.stderr)
        return
    i = t.index("{", m.end())
    depth = 0
    for j in range(i, len(t)):
        if t[j] == "{":
            depth += 1
        elif t[j] == "}":
            depth -= 1
            if depth == 0:
                break
    t = t[:m.start()] + "\n" + t[j + 1:]
    open(path, "w", encoding="utf-8").write(t)


# Dolphin's folder picker (its own file browser screen) is not offered anywhere
fb = os.path.join(pkg_dir, "utils", "FileBrowserHelper.kt")
if os.path.exists(fb):
    for fn in ("createDirectoryPickerIntent", "getSelectedPath", "runAfterExtensionCheck"):
        remove_fun(fb, fn)
    t = open(fb, encoding="utf-8").read()
    t = t.replace("import org.dolphinemu.dolphinemu.activities.CustomFilePickerActivity\n", "")
    t = t.replace("object FileBrowserHelper {", "// Modified by Emuvo, 2026-11-22: without Dolphin's folder picker and its dialog\nobject FileBrowserHelper {", 1)
    open(fb, "w", encoding="utf-8").write(t)

# Dolphin's own start-up of its main screen (analytics question, TV channels, game from an intent)
sh = os.path.join(pkg_dir, "utils", "StartupHandler.kt")
if os.path.exists(sh):
    remove_fun(sh, "HandleInit")
    t = open(sh, encoding="utf-8").read()
    t = t.replace("import org.dolphinemu.dolphinemu.activities.EmulationActivity\n", "")
    open(sh, "w", encoding="utf-8").write(t)

# Dolphin's analytics consent window (Analytics is used by the native code; its dialog is UI)
an = os.path.join(pkg_dir, "utils", "Analytics.kt")
if os.path.exists(an):
    a = open(an, encoding="utf-8").read()
    a2 = re.sub(r"\n(\s*)AnalyticsDialog\(\)\.show\(activity\.supportFragmentManager, AnalyticsDialog\.TAG\)",
                r"\n\1// Modified by Emuvo, 2026-11-22: no Dolphin consent window (analytics stay off)", a)
    a2 = a2.replace("import org.dolphinemu.dolphinemu.dialogs.AnalyticsDialog\n", "")
    if "AnalyticsDialog" in a2:
        print("WARNING: Analytics still opens Dolphin's dialog", file=sys.stderr)
    open(an, "w", encoding="utf-8").write(a2)

# 3. code reachable from the roots
COMMENT = re.compile(r"//[^\n]*|/\*.*?\*/", re.S)
DECL = re.compile(r"\b(?:class|object|interface|typealias)\s+([A-Z]\w*)")
# top-level functions / properties visible outside their file (private ones are not)
TOPFUN = re.compile(r"^(?:@\w+(?:\([^)]*\))?\s+)*(?:(?:internal|public|inline|suspend|operator|infix|const)\s+)*(?:fun|val|var)\s+(?:<[^>]*>\s*)?(?:[\w.<>?, ]+\.)?(\w+)", re.M)
PRIVATE_DECL = re.compile(r"^private\s+(?:data\s+|sealed\s+|enum\s+|abstract\s+|open\s+)*(?:class|object|interface)\s+([A-Z]\w*)", re.M)
IDENT = re.compile(r"\b[A-Za-z_]\w*\b")

files = []
for root, _, names in os.walk(java):
    for n in names:
        if n.endswith((".kt", ".java")):
            files.append(os.path.join(root, n))
mb_files = []
for root, _, names in os.walk(mb):
    for n in names:
        if n.endswith((".kt", ".java")):
            mb_files.append(os.path.join(root, n))

PKG = re.compile(r"^\s*package\s+([\w.]+)", re.M)
IMPORT = re.compile(r"^\s*import\s+(?:static\s+)?([\w.]+?)(\.\*)?\s*(?:as\s+(\w+))?\s*;?\s*$", re.M)
QUALIFIED = re.compile(r"\b(org\.dolphinemu\.dolphinemu(?:\.[a-z]\w*)*)\.([A-Z]\w*)")
declares, tokens, package, imports, wildcards, qualified = {}, {}, {}, {}, {}, {}
for f in files + mb_files:
    text = open(f, encoding="utf-8", errors="replace").read()
    code = COMMENT.sub(" ", text)
    m = PKG.search(code)
    package[f] = m.group(1) if m else ""
    imp, wild = {}, set()
    for full, star, alias in IMPORT.findall(code):
        if star:
            wild.add(full)
        else:
            pk, _, name = full.rpartition(".")
            imp[alias or name] = (pk, name)
            # import of a nested class: Outer.Inner -> Outer's package too
            pk2, _, outer = pk.rpartition(".")
            if outer[:1].isupper():
                imp.setdefault(outer, (pk2, outer))
    imports[f], wildcards[f] = imp, wild
    qualified[f] = set(QUALIFIED.findall(code))
    names = set(DECL.findall(code)) - set(PRIVATE_DECL.findall(code))
    if f.endswith(".kt"):
        # top-level functions / properties (not indented)
        names |= {m for m in TOPFUN.findall(code)}
    names.add(os.path.splitext(os.path.basename(f))[0])
    declares[f] = names
    tokens[f] = set(IDENT.findall(code))

by_name = {}
for f, names in declares.items():
    if f in mb_files:
        continue
    for n in names:
        by_name.setdefault(n, set()).add(f)


def resolve(f, t):
    """The files a name used in file f can mean: an import, then f's own package, then a
    wildcard import (Kotlin / Java resolution); a name nobody declares means nothing."""
    cands = by_name.get(t)
    if not cands:
        return ()
    if t in imports[f]:
        pk, name = imports[f][t]
        return [g for g in cands if package[g] == pk and name in declares[g]]
    same = [g for g in cands if package[g] == package[f]]
    if same:
        return same
    return [g for g in cands if package[g] in wildcards[f]]

# classes Dolphin's native code finds by name (Source/Android/jni, FindClass / IDCache)
JNI = ["NativeLibrary", "ARCheat", "GeckoCheat", "GraphicsMod", "GraphicsModGroup", "PatchCheat", "CoreDevice",
       "InputDetector", "Control", "ControlGroup", "ControlGroupContainer", "ControlReference", "EmulatedController",
       "NumericSetting", "NetplaySession", "Player", "RiivolutionPatches", "SkylanderPair", "GameFile",
       "GameFileCache", "Analytics", "AudioUtils", "BooleanSupplier", "CompressCallback", "ContentHandler",
       "NetworkHelper", "PermissionsHandler", "WiiUpdateCallback", "DolphinApplication", "DirectoryInitialization"]
roots = set(mb_files)
roots.add(nl)
roots.add(os.path.join(pkg_dir, "activities", "EmulationActivity.kt"))
roots.add(os.path.join(pkg_dir, "fragments", "EmulationFragment.kt"))
for n in JNI:
    roots |= {f for f in by_name.get(n, ()) if os.path.basename(f).startswith(n + ".")}


def binding_layouts(toks):
    # FragmentEmulationBinding -> fragment_emulation
    out = set()
    for t in toks:
        if t.endswith("Binding") and len(t) > 7:
            out.add(re.sub(r"(?<!^)(?=[A-Z])", "_", t[:-7]).lower())
    return out


def res_files(kind):
    out = {}
    for d in os.listdir(res):
        if d == kind or d.startswith(kind + "-"):
            for n in os.listdir(os.path.join(res, d)):
                out.setdefault(os.path.splitext(n)[0], []).append(os.path.join(res, d, n))
    return out


layouts, menus = res_files("layout"), res_files("menu")
keep = set()
keep_res = set()
work = list(roots)


def keep_layout(p):
    if p in keep_res:
        return
    keep_res.add(p)
    x = open(p, encoding="utf-8", errors="replace").read()
    # custom views and included layouts of a kept layout
    for cls in re.findall(r"org\.dolphinemu\.dolphinemu\.[\w.]*?\.?([A-Z]\w+)", x):
        work.extend(by_name.get(cls, ()))
    for inc in re.findall(r"@(?:layout|menu)/(\w+)", x):
        for q in layouts.get(inc, []) + menus.get(inc, []):
            keep_layout(q)


# Dolphin's Android TV browse screen (Leanback title view) is not in Emuvo
th = os.path.join(res, "values", "themes.xml")
if os.path.exists(th):
    t = open(th, encoding="utf-8").read()
    t = re.sub(r"\n\s*<item name=\"browseTitleViewLayout\">@layout/titleview</item>", "", t)
    open(th, "w", encoding="utf-8").write(t)

# layouts that other resources name (styles, themes in values*/, xml/): kept with what they use
for d in os.listdir(res):
    if d.startswith(("layout", "menu")):
        continue
    for n in os.listdir(os.path.join(res, d)):
        x = open(os.path.join(res, d, n), encoding="utf-8", errors="replace").read() if n.endswith(".xml") else ""
        for ref in re.findall(r"@(?:layout|menu)/(\w+)", x):
            for q in layouts.get(ref, []) + menus.get(ref, []):
                keep_layout(q)
res_text = {}
while work:
    f = work.pop()
    if f in keep:
        continue
    keep.add(f)
    toks = tokens.get(f, set())
    for t in toks:
        for g in resolve(f, t):
            if g not in keep:
                work.append(g)
    for pk, name in qualified.get(f, ()):
        for g in by_name.get(name, ()):
            if package[g] == pk and g not in keep:
                work.append(g)
    text = open(f, encoding="utf-8", errors="replace").read()
    refs = set(re.findall(r"R\.(?:layout|menu)\.(\w+)", text)) | binding_layouts(toks)
    for r in refs:
        for p in layouts.get(r, []) + menus.get(r, []):
            keep_layout(p)
for p in [q for v in layouts.values() for q in v] + [q for v in menus.values() for q in v]:
    if p in keep_res:
        continue
    # referenced from other kept resources (styles, values)?
    os.remove(p)

removed = [f for f in files if f not in keep]
for f in removed:
    os.remove(f)
# empty folders
for root, dirs, names in sorted(os.walk(java), key=lambda x: -len(x[0])):
    if not os.listdir(root):
        os.rmdir(root)

kept = sorted(os.path.relpath(f, java) for f in files if f in keep)
ui_left = [k for k in kept if re.search(r"(Activity|Fragment|Dialog|Adapter|ViewHolder|Presenter)\.(kt|java)$", k)]
print("dolphin trim-ui: kept %d of %d code files, removed %d; layouts/menus kept %d of %d"
      % (len(kept), len(files), len(removed), len(keep_res),
         sum(len(v) for v in layouts.values()) + sum(len(v) for v in menus.values())), file=sys.stderr)
print("dolphin trim-ui: UI classes left: " + (", ".join(ui_left) or "none"), file=sys.stderr)
with open(os.path.join(dol, "MB_TRIMMED.txt"), "w") as out:
    out.write("kept:\n" + "\n".join(kept) + "\n\nlayouts/menus kept:\n"
              + "\n".join(sorted(os.path.relpath(p, res) for p in keep_res)) + "\n")
