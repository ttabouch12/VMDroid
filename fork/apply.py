#!/usr/bin/env python3
"""Turn an Artemis checkout into "VMDroid": Artemis' streaming client with the VMDroid companion built in.

Usage: apply.py ARTEMIS_DIR VMDROID_CLIENT_DIR
Every change to Artemis' own files is a small, marked edit so new Artemis versions can be merged easily.
The VMDroid code itself is copied in unchanged (package com.vmdroid.nav, resources prefixed vmd_).
"""
import os, re, shutil, sys

art, cli = sys.argv[1], sys.argv[2]
app = os.path.join(art, "app")
main = os.path.join(app, "src", "main")

def edit(path, fn):
    p = os.path.join(art, path); s = open(p).read(); n = fn(s)
    if n == s: print("unchanged:", path)
    open(p, "w").write(n)

# 1. build.gradle: own app id and name, Android 8+ (VMDroid's own minimum)
def gradle(s):
    s = s.replace('applicationId "com.limelight"', 'applicationId "com.vmdroid.stream" // VMDROID-HOOK')
    s = re.sub(r'\n(\s*)applicationIdSuffix "\.noir"', r'\n\1// VMDROID-HOOK: no ".noir" suffix', s)
    s = s.replace('resValue "string", "app_label", "Artemis"', 'resValue "string", "app_label", "VMDroid" // VMDROID-HOOK')
    s = re.sub(r'minSdk \d+', 'minSdk 26 // VMDROID-HOOK', s, count=1)
    return s
edit("app/build.gradle", gradle)

# 2. manifest: VMDroid's permissions and components; VMDroid is the launcher icon, Artemis' server list is reached from it
cm = open(os.path.join(cli, "AndroidManifest.xml")).read()
perms = re.findall(r'\s*<uses-permission [^>]*/>', cm)
comps = cm[cm.index(">", cm.index("<application")) + 1: cm.index("</application>")]
def manifest(s):
    have = set(re.findall(r'uses-permission android:name="([^"]+)"', s))
    add = "".join(p for p in perms if re.search(r'name="([^"]+)"', p).group(1) not in have)
    s = s.replace("<application", "<!-- VMDROID-HOOK: permissions -->" + add + "\n    <application", 1)
    # PcView stops being a launcher entry (VMDroid's Main is the one icon)
    i = s.index('android:name=".PcView"')
    j = s.index("</activity>", i)
    block = re.sub(r'\s*<category android:name="android.intent.category.(LAUNCHER|MULTIWINDOW_LAUNCHER|LEANBACK_LAUNCHER)"\s*/>', "", s[i:j])
    s = s[:i] + block + s[j:]
    k = s.rindex("</application>")
    return s[:k] + "    <!-- VMDROID-HOOK: VMDroid components -->" + comps + "</application>" + s[k + len("</application>"):]
edit("app/src/main/AndroidManifest.xml", manifest)

# release builds shrink code: keep VMDroid's classes (some are reached by name, e.g. DirectPair)
pro = os.path.join(app, "proguard-rules.pro")
with open(pro, "a") as f: f.write("\n# VMDROID-HOOK\n-keep class com.vmdroid.** { *; }\n")

# 3. VMDroid code and resources, copied in as they are
shutil.copytree(os.path.join(cli, "src", "com", "vmdroid"), os.path.join(main, "java", "com", "vmdroid"), dirs_exist_ok=True)
# one-app-only code that calls the streaming client directly (silent pairing)
shutil.copytree(os.path.join(os.path.dirname(os.path.abspath(__file__)), "src", "com", "vmdroid"), os.path.join(main, "java", "com", "vmdroid"), dirs_exist_ok=True)
for sub in ("drawable", "layout", "xml"):
    for f in os.listdir(os.path.join(cli, "res", sub)):
        os.makedirs(os.path.join(main, "res", sub), exist_ok=True)
        shutil.copy(os.path.join(cli, "res", sub, f), os.path.join(main, "res", sub, f))
shutil.copy(os.path.join(cli, "res", "values", "strings.xml"), os.path.join(main, "res", "values", "vmd_strings.xml"))
print("VMDroid merged into", art)
