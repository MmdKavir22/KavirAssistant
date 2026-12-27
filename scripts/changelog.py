#!/usr/bin/env python3
"""Builds the release notes: one list of changes, used by the app and by GitHub Releases.

Text comes only from release-notes.md (written by a person) or from commit subjects that start
with feat:, fix:, perf:, ui: or remove:. Nothing is guessed.
"""
import argparse, hashlib, json, os, re, sys
from datetime import datetime, timedelta, timezone

SECTIONS = ["new", "improved", "fixed", "ui", "removed"]
HEADINGS = {
    "new": ("✨ امکانات تازه", "✨ New Features"),
    "improved": ("⚡ بهبودها", "⚡ Improvements"),
    "fixed": ("🐛 رفع اشکال‌ها", "🐛 Bug Fixes"),
    "ui": ("🎨 تغییرات ظاهری", "🎨 UI Improvements"),
    "removed": ("🗑️ حذف‌شده‌ها", "🗑️ Removed"),
}
PREFIX = {"feat": "new", "perf": "improved", "fix": "fixed", "ui": "ui", "remove": "removed"}
TEHRAN = timezone(timedelta(hours=3, minutes=30))


def empty_entry():
    return {"summary": {"fa": "", "en": ""},
            "sections": {s: {"fa": [], "en": []} for s in SECTIONS}}


def has_items(e):
    return any(e["sections"][s][l] for s in SECTIONS for l in ("fa", "en"))


def parse_notes(text):
    """'# fa' / '# en' pick the language, '## new' etc. the section, '- ' starts an item."""
    text = re.sub(r"<!--.*?-->", "", text, flags=re.S)
    e, lang, section = empty_entry(), None, None
    for number, raw in enumerate(text.splitlines(), 1):
        line = raw.strip()
        if not line:
            continue
        if line.startswith("## "):
            section = line[3:].strip().lower()
            if section not in SECTIONS:
                sys.exit(f"release-notes.md line {number}: unknown section '{section}'. Use: {', '.join(SECTIONS)}")
        elif line.startswith("# "):
            lang, section = line[2:].strip().lower(), None
            if lang not in ("fa", "en"):
                sys.exit(f"release-notes.md line {number}: use '# fa' or '# en'")
        elif lang is None:
            sys.exit(f"release-notes.md line {number}: start with '# fa' or '# en'")
        elif section is None:
            e["summary"][lang] = (e["summary"][lang] + " " + line).strip()
        elif line.startswith(("- ", "* ")):
            e["sections"][section][lang].append(line[2:].strip())
        else:
            sys.exit(f"release-notes.md line {number}: an item must start with '- '")
    # A language that was left out gets the other language's text.
    for a, b in (("fa", "en"), ("en", "fa")):
        if not e["summary"][a]:
            e["summary"][a] = e["summary"][b]
        for s in SECTIONS:
            if not e["sections"][s][a]:
                e["sections"][s][a] = list(e["sections"][s][b])
    return e


def parse_commits(subjects):
    e, seen = empty_entry(), set()
    for subject in subjects:
        m = re.match(r"^(\w+)(\([^)]*\))?!?:\s*(.+)$", subject.strip())
        if not m or m.group(1).lower() not in PREFIX:
            continue  # docs, refactor, chore, ci, "Upload files": not for users
        text = m.group(3).strip()
        text = text[0].upper() + text[1:]
        if text.lower() in seen:
            continue
        seen.add(text.lower())
        for lang in ("fa", "en"):
            e["sections"][PREFIX[m.group(1).lower()]][lang].append(text)
    return e


def readable(iso):
    d = datetime.fromisoformat(iso.replace("Z", "+00:00")).astimezone(TEHRAN)
    return f"{d:%B} {d.day}, {d.year}"


def block(entry, lang):
    i = 0 if lang == "fa" else 1
    out = []
    if entry["summary"][lang]:
        out += [entry["summary"][lang], ""]
    for s in SECTIONS:
        items = entry["sections"][s][lang]
        if items:
            out += [f"### {HEADINGS[s][i]}", ""] + [f"- {x}" for x in items] + [""]
    return out


def markdown(e):
    out = [f"## 🚀 Version {e['version']}", "", f"📅 Release Date: {readable(e['date'])}", ""]
    out += block(e, "fa")
    if block(e, "en") != block(e, "fa"):
        out += ["<details>", "<summary>🌐 English</summary>", ""] + block(e, "en") + ["</details>", ""]
    out += ["### 📦 Downloads", "", f"- [Download APK]({e['apk']})", ""]
    return "\n".join(out)


def read(path, default=""):
    if path and os.path.isfile(path):
        with open(path, encoding="utf-8") as f:
            return f.read()
    return default


def write(path, text):
    with open(path, "w", encoding="utf-8") as f:
        f.write(text)


def generate(a):
    # GitHub knows when each older release really was published.
    published = {}
    for line in read(a.releases).splitlines():
        if line.strip():
            r = json.loads(line)
            if not r.get("draft") and r.get("published_at"):
                published[r["tag_name"]] = r["published_at"]

    previous = read(a.previous) or read(a.seed) or '{"releases": []}'
    history = []
    for old in json.loads(previous)["releases"]:
        if old["tag"] == a.tag or old["tag"] not in published:
            continue  # this build run again, or a release that was deleted
        old["date"] = published[old["tag"]]
        base = f"https://github.com/{a.repo}/releases"
        old.setdefault("url", f"{base}/tag/{old['tag']}")
        old.setdefault("apk", f"{base}/download/{old['tag']}/KavirAssistant.apk")
        history.append(old)

    entry, digest = empty_entry(), ""
    notes = read(a.notes)
    if notes.strip():
        parsed = parse_notes(notes)
        digest = hashlib.sha256(json.dumps(parsed, sort_keys=True).encode()).hexdigest()
        if not has_items(parsed):
            digest = ""
        elif any(old.get("notesHash") == digest for old in history):
            print("release-notes.md was already published; using commit messages instead.")
            digest = ""
        else:
            entry = parsed
    if not has_items(entry):
        entry = parse_commits(read(a.commits).splitlines())

    publish = has_items(entry)
    if publish:
        base = f"https://github.com/{a.repo}/releases"
        entry.update(tag=a.tag, version=a.version, code=a.code, date=a.date, notesHash=digest,
                     url=f"{base}/tag/{a.tag}", apk=f"{base}/download/{a.tag}/KavirAssistant.apk")
        history.append(entry)
        write(a.body, markdown(entry))
    history.sort(key=lambda r: r["code"], reverse=True)
    write(a.out, json.dumps({"releases": history}, ensure_ascii=False, indent=1) + "\n")
    print(f"publish={'true' if publish else 'false'}")
    if os.environ.get("GITHUB_OUTPUT"):
        with open(os.environ["GITHUB_OUTPUT"], "a") as f:
            f.write(f"publish={'true' if publish else 'false'}\n")


def stamp(a):
    """Replaces the build time with the date GitHub really published the release."""
    data = json.loads(read(a.out))
    entry = next(r for r in data["releases"] if r["tag"] == a.tag)
    entry["date"] = a.date
    write(a.out, json.dumps(data, ensure_ascii=False, indent=1) + "\n")
    write(a.body, markdown(entry))


def main():
    p = argparse.ArgumentParser()
    p.add_argument("command", choices=["generate", "stamp"])
    p.add_argument("--tag", required=True)
    p.add_argument("--version")
    p.add_argument("--code", type=int)
    p.add_argument("--repo")
    p.add_argument("--date", default=datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"))
    p.add_argument("--notes", default="release-notes.md")
    p.add_argument("--seed", default="changelog/seed.json")
    p.add_argument("--previous")
    p.add_argument("--releases")
    p.add_argument("--commits")
    p.add_argument("--out", default="changelog.json")
    p.add_argument("--body", default="release-body.md")
    a = p.parse_args()
    generate(a) if a.command == "generate" else stamp(a)


if __name__ == "__main__":
    main()
