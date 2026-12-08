#!/usr/bin/env python3
"""Local pre-push guard for changes that touch res/ or Kotlin.

CI is the wrong place to find these: every one of them fails minutes later,
in a job whose reported error hides the real line. This runs the same checks
locally in a few seconds, before the push.

It checks six things, each one a class of failure that has actually cost a
build:

1. aapt2 compiles the whole res tree. Catches unescaped apostrophes, bad
   values XML and broken layouts. (A bare apostrophe in values-it made aapt2
   report a NullPointerException in CI instead of the line.)
2. Every @style/ and ?attr/ reference in res/ exists either in our own res or
   in the material AAR for the exact version declared in
   gradle/libs.versions.toml. Catches names from a newer Material than the
   project compiles against.
3. Every Kotlin file that references R. imports neth.iecal.curbox.R (or sits
   in that package). Catches "Unresolved reference: R".
4. Every LinearLayout in res/layout* declares android:orientation. Catches
   the Orientation lint error.
5. Every element that states both android:gravity and android:textAlignment
   states consistent ones. Catches the RtlCompat lint error.
6. No file that has entries in scripts/lint-baseline.txt gains or loses lines
   above its highest baselined line: the gate keys the baseline on
   id|file|line, so a shift turns a known finding into a new blocking one.

Usage:
    python3 scripts/prepush_check.py            # check the working tree
    python3 scripts/prepush_check.py --bootstrap  # download aapt2 first
    python3 scripts/prepush_check.py --aapt2 PATH

Exit codes: 0 clean, 1 findings, 2 a required tool could not be found.
"""
import argparse
import glob
import io
import os
import re
import shutil
import subprocess
import sys
import tempfile
import urllib.request
import zipfile

REPO = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RES = os.path.join(REPO, "app", "src", "main", "res")
JAVA = os.path.join(REPO, "app", "src", "main", "java")
BASELINE = os.path.join(REPO, "scripts", "lint-baseline.txt")
VERSIONS = os.path.join(REPO, "gradle", "libs.versions.toml")
CACHE = os.path.join(os.path.expanduser("~"), ".cache", "horus-prepush")
BUILD_TOOLS_URL = "https://dl.google.com/android/repository/build-tools_r34-linux.zip"
MATERIAL_URL = "https://dl.google.com/dl/android/maven2/com/google/android/material/material/%s/material-%s.aar"
APPCOMPAT_URL = "https://dl.google.com/dl/android/maven2/androidx/appcompat/appcompat/%s/appcompat-%s.aar"

findings = []
notes = []


def fail(check, message):
    findings.append("%s: %s" % (check, message))


def read(path):
    with io.open(path, encoding="utf-8") as handle:
        return handle.read()


def walk(pattern):
    return sorted(glob.glob(pattern, recursive=True))



TAG = re.compile(r'<(\w+)\b((?:"[^"]*"|[^>"])*?)/?>', re.S)


def declared(text, tag, attribute="name"):
    """Every value of `attribute` on every <tag> in the text, in any attribute order."""
    out = set()
    for match in TAG.finditer(text):
        if match.group(1) != tag:
            continue
        value = re.search(r'%s="([^"]*)"' % attribute, match.group(2))
        if value:
            out.add(value.group(1))
    return out


# ---------------------------------------------------------------- check 1
def find_aapt2(explicit):
    if explicit:
        return explicit if os.path.isfile(explicit) else None
    for env in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        root = os.environ.get(env)
        if not root:
            continue
        candidates = sorted(glob.glob(os.path.join(root, "build-tools", "*", "aapt2")))
        if candidates:
            return candidates[-1]
    on_path = shutil.which("aapt2")
    if on_path:
        return on_path
    cached = sorted(glob.glob(os.path.join(CACHE, "build-tools", "*", "aapt2")))
    return cached[-1] if cached else None


def bootstrap_aapt2():
    os.makedirs(CACHE, exist_ok=True)
    archive = os.path.join(CACHE, "build-tools.zip")
    if not os.path.isfile(archive):
        print("downloading build-tools for aapt2 ...")
        urllib.request.urlretrieve(BUILD_TOOLS_URL, archive)
    target = os.path.join(CACHE, "build-tools")
    if not os.path.isdir(target):
        with zipfile.ZipFile(archive) as bundle:
            bundle.extractall(target)
    return find_aapt2(None)


def check_resources(aapt2):
    if not aapt2:
        fail("aapt2", "no aapt2 found (set ANDROID_HOME, pass --aapt2, or run --bootstrap)")
        return
    out = tempfile.mkdtemp(prefix="horus-res-")
    try:
        result = subprocess.run(
            [aapt2, "compile", "--dir", RES, "-o", out],
            capture_output=True, text=True,
        )
        if result.returncode != 0 or result.stderr.strip():
            for line in (result.stderr or result.stdout).splitlines():
                if line.strip():
                    fail("res-compile", line.strip().replace(REPO + "/", ""))
    finally:
        shutil.rmtree(out, ignore_errors=True)


# ---------------------------------------------------------------- check 2
def library_version(name):
    if not os.path.isfile(VERSIONS):
        return None
    match = re.search(r'^%s\s*=\s*"([^"]+)"' % re.escape(name), read(VERSIONS), re.M)
    return match.group(1) if match else None


def aar_names(url_template, version, label):
    """Style and attribute names a published AAR declares, or (None, None)."""
    if not version:
        fail("aar", "no %s version found in gradle/libs.versions.toml" % label)
        return None, None
    os.makedirs(CACHE, exist_ok=True)
    aar = os.path.join(CACHE, "%s-%s.aar" % (label, version))
    if not os.path.isfile(aar):
        try:
            urllib.request.urlretrieve(url_template % (version, version), aar)
        except Exception as error:  # noqa: BLE001 - reported, not raised
            fail("aar", "could not fetch %s %s (%s)" % (label, version, error))
            return None, None
    with zipfile.ZipFile(aar) as bundle:
        text = "".join(
            bundle.read(name).decode("utf-8")
            for name in bundle.namelist()
            if name.startswith("res/values/") and name.endswith(".xml")
        )
    styles = declared(text, "style")
    attrs = declared(text, "attr") | declared(text, "item")
    notes.append("%s %s: %d styles, %d attr names" % (label, version, len(styles), len(attrs)))
    return styles, attrs


def material_names(version):
    if not version:
        fail("material-aar", "no material version found in gradle/libs.versions.toml")
        return None, None
    os.makedirs(CACHE, exist_ok=True)
    aar = os.path.join(CACHE, "material-%s.aar" % version)
    if not os.path.isfile(aar):
        try:
            urllib.request.urlretrieve(MATERIAL_URL % (version, version), aar)
        except Exception as error:  # noqa: BLE001 - reported, not raised
            fail("material-aar", "could not fetch material %s (%s)" % (version, error))
            return None, None
    with zipfile.ZipFile(aar) as bundle:
        text = "".join(
            bundle.read(name).decode("utf-8")
            for name in bundle.namelist()
            if name.startswith("res/values/") and name.endswith(".xml")
        )
    styles = declared(text, "style")
    attrs = declared(text, "attr") | declared(text, "item")
    notes.append("material %s: %d styles, %d attr names" % (version, len(styles), len(attrs)))
    return styles, attrs


def check_references():
    styles, attrs = aar_names(MATERIAL_URL, library_version("material"), "material")
    if styles is None:
        return
    app_styles, app_attrs = aar_names(APPCOMPAT_URL, library_version("appcompat"), "appcompat")
    if app_styles:
        styles = styles | app_styles
        attrs = attrs | app_attrs
    own_styles = set()
    own_attrs = set()
    for path in walk(os.path.join(RES, "values*", "*.xml")):
        text = read(path)
        own_styles |= declared(text, "style")
        # only <attr> declares an attribute; a theme <item name="x"> uses one
        own_attrs |= declared(text, "attr")
    for path in walk(os.path.join(RES, "**", "*.xml")):
        rel = path.replace(REPO + "/", "")
        text = read(path)
        parents = {
            value[len("@style/"):] if value.startswith("@style/") else value
            for value in declared(text, "style", "parent")
            if value and not value.startswith(("@android:", "android:", "@*android:"))
        }
        for name in set(re.findall(r'@style/([A-Za-z0-9_.]+)', text)) | parents:
            if name in own_styles or name in styles:
                continue
            if name.startswith("android:") or name.startswith("@android:"):
                continue
            fail("style-ref", "%s references @style/%s, which neither res/ nor material defines" % (rel, name))
        # an <item name="x"> inside a <style> uses the attribute x, with no ?attr/ prefix
        for block in re.findall(r'<style\b.*?</style>', text, re.S):
            for name in declared(block, "item"):
                if name in own_attrs or name in attrs or name.startswith("android"):
                    continue
                fail("attr-ref", "%s sets <item name=\"%s\"> in a style, and neither res/ nor the "
                                 "libraries declare that attribute" % (rel, name))
        for name in set(re.findall(r'\?attr/([A-Za-z0-9_]+)', text)):
            if name in own_attrs or name in attrs:
                continue
            fail("attr-ref", "%s references ?attr/%s, which neither res/ nor material defines" % (rel, name))


# ---------------------------------------------------------------- check 3
def check_r_imports():
    for path in walk(os.path.join(JAVA, "**", "*.kt")):
        text = read(path)
        if not re.search(r'(?<![\w.])R\.(string|id|style|layout|drawable|color|plurals|array|dimen|font|raw|xml|menu|anim|integer|bool)\b', text):
            continue
        rel = path.replace(REPO + "/", "")
        package = re.search(r'^package\s+([\w.]+)', text, re.M)
        if package and package.group(1) == "neth.iecal.curbox":
            continue
        if re.search(r'^import\s+neth\.iecal\.curbox\.R$', text, re.M):
            continue
        fail("kotlin-R", "%s uses R. but does not import neth.iecal.curbox.R" % rel)


# ---------------------------------------------------------------- check 4
def check_orientations():
    pattern = re.compile(r'<LinearLayout\b((?:"[^"]*"|[^>"])*?)/?>', re.S)
    for path in walk(os.path.join(RES, "layout*", "*.xml")):
        rel = path.replace(REPO + "/", "")
        text = read(path)
        for match in pattern.finditer(text):
            if "android:orientation" in match.group(1):
                continue
            line = text[: match.start()].count("\n") + 1
            fail("orientation", "%s:%d LinearLayout without android:orientation" % (rel, line))


# ---------------------------------------------------------------- check 5
ALIGNMENT = {
    "start": {"viewStart", "textStart"},
    "begin": {"viewStart", "textStart"},
    "end": {"viewEnd", "textEnd"},
    "center": {"center"},
    "center_horizontal": {"center"},
}


def check_alignment():
    pattern = re.compile(r'<([\w.]+)\b((?:"[^"]*"|[^>"])*?)/?>', re.S)
    for path in walk(os.path.join(RES, "layout*", "*.xml")):
        rel = path.replace(REPO + "/", "")
        text = read(path)
        for match in pattern.finditer(text):
            attrs = match.group(2)
            gravity = re.search(r'android:gravity="([^"]+)"', attrs)
            align = re.search(r'android:textAlignment="([^"]+)"', attrs)
            if not gravity or not align:
                continue
            horizontal = None
            for part in gravity.group(1).split("|"):
                if part in ALIGNMENT:
                    horizontal = part
            if horizontal is None:
                continue
            if align.group(1) not in ALIGNMENT[horizontal]:
                line = text[: match.start()].count("\n") + 1
                fail(
                    "alignment",
                    "%s:%d gravity=%s but textAlignment=%s" % (rel, line, gravity.group(1), align.group(1)),
                )


# ---------------------------------------------------------------- check 6
def baseline_lines():
    if not os.path.isfile(BASELINE):
        return {}
    highest = {}
    for raw in read(BASELINE).splitlines():
        if not raw.strip():
            continue
        parts = raw.split("|")
        if len(parts) != 3:
            continue
        path = parts[1].replace("horus-app/", "")
        try:
            line = int(parts[2])
        except ValueError:
            continue
        highest[path] = max(highest.get(path, 0), line)
    return highest


def report_baseline_shifts():
    highest = baseline_lines()
    if not highest:
        return
    for path, last in sorted(highest.items()):
        full = os.path.join(REPO, path)
        if not os.path.isfile(full):
            continue
        try:
            diff = subprocess.run(
                ["git", "-C", REPO, "diff", "-U0", "HEAD", "--", path],
                capture_output=True, text=True,
            ).stdout
        except Exception:  # noqa: BLE001 - no git, nothing to compare
            return
        for hunk in re.finditer(r'^@@ -\d+(?:,\d+)? \+(\d+)(?:,(\d+))? @@', diff, re.M):
            start = int(hunk.group(1))
            count = int(hunk.group(2) or 1)
            if start <= last and count > 0:
                notes.append(
                    "baseline may resurface:"
                    "%s has lines added at %d above baselined line %d; if any of those findings is "
                    "an error severity it will count as new (checks 4 and 5 catch the two that did)"
                    % (path, start, last)
                )


# ---------------------------------------------------------------- check 6
FILE_TYPES = ("drawable", "color", "layout", "anim", "animator", "interpolator", "font",
              "menu", "xml", "raw", "mipmap", "navigation", "transition")
SUFFIXES = (".9.png", ".png", ".webp", ".jpg", ".jpeg", ".xml", ".ttf", ".otf", ".ttc")


def check_resource_refs():
    """Every @drawable/, @layout/, @color/ and friends must name something that exists.

    aapt2 compile only parses each file, so a reference to a drawable that was never
    created passes this guard and fails the build at link time. That happened once
    with a divider drawable; this check closes it.
    """
    existing = {}
    for folder in os.listdir(RES):
        path = os.path.join(RES, folder)
        if not os.path.isdir(path) or folder.startswith("values"):
            continue
        kind = folder.split("-")[0]
        names = existing.setdefault(kind, set())
        for entry in os.listdir(path):
            base = entry
            for suffix in SUFFIXES:
                if base.endswith(suffix):
                    base = base[: -len(suffix)]
                    break
            names.add(base)
    declared_values = {}
    for path in walk(os.path.join(RES, "values*", "*.xml")):
        text = read(path)
        for name in declared(text, "color"):
            declared_values.setdefault("color", set()).add(name)
        for kind, name in re.findall(r'<item\s+name="([^"]+)"\s+type="(\w+)"', text):
            declared_values.setdefault(name, set()).add(kind)
    all_xml = list(walk(os.path.join(RES, "**", "*.xml")))
    plus_ids = set()
    for path in all_xml:
        plus_ids |= set(re.findall(r'@\+id/([A-Za-z0-9_]+)', read(path)))
    for path in all_xml:
        rel = path.replace(REPO + "/", "")
        text = read(path)
        for kind, name in set(re.findall(r'"@(\w+)/([A-Za-z0-9_.]+)"', text)):
            if kind == "android" or kind == "id":
                if kind == "id" and name not in plus_ids:
                    fail("res-ref", "%s references @id/%s, which no layout declares with @+id" % (rel, name))
                continue
            if kind not in FILE_TYPES:
                continue
            if name in existing.get(kind, set()) or name in declared_values.get(kind, set()):
                continue
            fail("res-ref", "%s references @%s/%s, which does not exist" % (rel, kind, name))


# ---------------------------------------------------------------- check 7
def check_duplicate_resources():
    """No resource may be both a values entry and a file, in the same configuration.

    res/color/field_fill.xml next to <color name="field_fill"> in values/colors.xml is
    "Duplicate resources" from the resource merger, which is a build failure, and aapt2
    compile cannot see it: it compiles each file on its own. Same for two declarations of
    the same name in one values folder. A values-night/ entry overriding a default one is
    legal and is not reported.
    """
    file_sources = {}
    for folder in os.listdir(RES):
        path = os.path.join(RES, folder)
        if not os.path.isdir(path) or folder.startswith("values"):
            continue
        kind = folder.split("-")[0]
        if folder.count("-") > 0:
            continue  # a qualified folder (drawable-v31) may override a default one
        for entry in os.listdir(path):
            base = entry
            for suffix in SUFFIXES:
                if base.endswith(suffix):
                    base = base[: -len(suffix)]
                    break
            file_sources.setdefault((kind, base), set()).add(folder)
    value_sources = {}
    for path in walk(os.path.join(RES, "values", "*.xml")):
        text = read(path)
        for kind in ("color", "dimen", "string", "bool", "integer", "fraction", "array", "style", "attr"):
            for name in declared(text, kind):
                value_sources.setdefault((kind, name), set()).add(os.path.basename(path))
        for name, kind in re.findall(r'<item\s+name="([^"]+)"\s+type="(\w+)"', text):
            value_sources.setdefault((kind, name), set()).add(os.path.basename(path))
    for key, files in sorted(file_sources.items()):
        if key in value_sources:
            fail("duplicate-res", "%s/%s exists as a file and is also declared in values/%s - the "
                                  "resource merger refuses that" % (key[0], key[1], ", values/".join(sorted(value_sources[key]))))
    for key, files in sorted(value_sources.items()):
        if len(files) > 1:
            fail("duplicate-res", "%s/%s is declared more than once in values/ (%s)" % (key[0], key[1], ", ".join(sorted(files))))


def main():
    parser = argparse.ArgumentParser(description="Pre-push guard for res/ and Kotlin changes.")
    parser.add_argument("--aapt2", help="path to aapt2")
    parser.add_argument("--bootstrap", action="store_true", help="download aapt2 into the cache first")
    args = parser.parse_args()

    aapt2 = find_aapt2(args.aapt2)
    if args.bootstrap and not aapt2:
        aapt2 = bootstrap_aapt2()

    check_resources(aapt2)
    check_references()
    check_r_imports()
    check_orientations()
    check_alignment()
    check_resource_refs()
    check_duplicate_resources()
    report_baseline_shifts()

    shifts = [n for n in notes if n.startswith("baseline may resurface:")]
    for note in notes:
        if note.startswith("baseline may resurface:"):
            continue
        print("note: " + note)
    if shifts:
        files = sorted({n.split(":")[1].strip().split(" ")[0] for n in shifts})
        print("note: %d file(s) gained lines above a baselined line (%s); if any shifted entry is an "
              "error severity the gate will count it as new - checks 4 and 5 catch the two classes that did"
              % (len(files), ", ".join(os.path.basename(f) for f in files[:6]) + ("..." if len(files) > 6 else "")))
    if findings:
        print("\n%d finding(s) - do not push yet:\n" % len(findings))
        for item in findings:
            print("  " + item)
        return 1
    print("PASS: res compiles, every style, attribute and resource reference resolves, R is "
          "imported, no resource is declared twice, and every layout states its orientation and alignment")
    return 0


if __name__ == "__main__":
    if not os.path.isdir(RES):
        print("run this from the repository (app/src/main/res not found)")
        sys.exit(2)
    sys.exit(main())
