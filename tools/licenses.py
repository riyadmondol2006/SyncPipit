#!/usr/bin/env python3
"""Writes app/src/main/res/raw/licenses.json from what is really linked into a release.

App: the release runtime classpath as Gradle resolves it, with the licence each library states in its POM.
Engine: the Go modules recorded in libsyncpipit.so, with the licence files from the module cache.

Needs built engine libraries, `go` on the PATH and network access. Run it from the project folder after changing dependencies.
"""
import json
import os
import re
import subprocess
import sys
import urllib.error
import urllib.request
import xml.etree.ElementTree as ET
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "app/src/main/res/raw/licenses.json"
ENGINE = ROOT / "engine/src/main/jniLibs/arm64-v8a/libsyncpipit.so"
REPOSITORIES = ["https://dl.google.com/android/maven2/", "https://repo1.maven.org/maven2/"]
APACHE = "https://www.apache.org/licenses/LICENSE-2.0.txt"
# Google's libraries that carry a renamed copy of Protocol Buffers state its licence only.
PROTOBUF = "https://raw.githubusercontent.com/protocolbuffers/protobuf/main/LICENSE"
OFL = "https://raw.githubusercontent.com/google/fonts/main/ofl/hankengrotesk/OFL.txt"
LICENSE_FILE = re.compile(r"^(licen[cs]e|copying|unlicense)([.\-_].*)?$", re.I)
NOTICE_FILE = re.compile(r"^notice([.\-_].*)?$", re.I)

texts: list[str] = []


def add_text(text: str) -> int:
    text = "\n".join(line.rstrip() for line in text.replace("\r\n", "\n").strip("\n").split("\n"))
    if text not in texts:
        texts.append(text)
    return texts.index(text)


def fetch(url: str) -> str | None:
    try:
        with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "licenses.py"}), timeout=30) as reply:
            return reply.read().decode()
    except urllib.error.HTTPError as error:
        if error.code == 404:
            return None
        raise


def pom_licenses(group: str, name: str, version: str) -> list[str]:
    """Licence names from the POM, or from the parent it inherits from."""
    path = f"{group.replace('.', '/')}/{name}/{version}/{name}-{version}.pom"
    text = next((text for text in (fetch(base + path) for base in REPOSITORIES) if text), None)
    if text is None:
        sys.exit(f"No POM for {group}:{name}:{version}")
    root = ET.fromstring(text)
    names = [e.text or "" for e in root.iterfind("./{*}licenses/{*}license/{*}name")]
    parent = root.find("./{*}parent")
    if names or parent is None:
        return names
    return pom_licenses(*(parent.findtext("{*}" + key) for key in ("groupId", "artifactId", "version")))


def kind(text: str) -> str:
    """Names a licence by the words only it contains."""
    flat = " ".join(text.split()).lower()
    if "apache license" in flat and "version 2.0" in flat:
        return "Apache-2.0"
    for name, short in (("lesser general public license", "LGPL"), ("affero general public license", "AGPL"), ("general public license", "GPL")):
        if name in flat[:200]:
            return f"{short}-{re.search(r'version ([0-9.]+)', flat).group(1)}"
    if "mozilla public license" in flat:
        return "MPL-2.0"
    if "sil open font license" in flat:
        return "OFL-1.1"
    if "permission is hereby granted, free of charge" in flat:
        return "MIT"
    if "redistribution and use in source and binary forms" in flat:
        return "BSD-3-Clause" if "neither the name" in flat or "names of its contributors" in flat else "BSD-2-Clause"
    if "permission to use, copy, modify, and/or distribute" in flat or "permission to use, copy, modify, and distribute" in flat:
        return "ISC"
    if "creative commons" in flat and "cc0" in flat or "public domain" in flat:
        return "Public domain"
    sys.exit(f"Unknown licence, please check it by hand:\n{text[:400]}")


def app_components() -> list[dict]:
    report = subprocess.run(
        ["./gradlew", ":app:dependencies", "--configuration", "releaseRuntimeClasspath", "-q"], cwd=ROOT, check=True, capture_output=True, text=True,
    ).stdout
    found: dict[tuple[str, str], str] = {}
    for line in report.splitlines():
        match = re.search(r"--- ([\w.\-]+):([\w.\-]+)(?::([\w.\-]+))?(?: -> (?:([\w.\-]+):([\w.\-]+):)?([\w.\-]+))?", line)
        if not match or "project" in line:
            continue
        group, name, asked, new_group, new_name, resolved = match.groups()
        if new_group:
            group, name = new_group, new_name
        version = resolved or asked
        if version and not name.endswith("-bom"):
            found[(group, name)] = version

    apache = add_text(fetch(APACHE))
    # One entry per project: "androidx.compose.ui" instead of its fifteen artifacts.
    projects: dict[str, set[str]] = {}
    protobuf = []
    items = sorted(found.items())
    with ThreadPoolExecutor(16) as pool:
        stated = list(pool.map(lambda item: pom_licenses(*item[0], item[1]), items))
    for ((group, name), version), names in zip(items, stated):
        if names and all("apache" in n.lower() for n in names):
            projects.setdefault(group, set()).add(version)
        elif "protobuf" in name and names == ["BSD-3-Clause"]:
            protobuf.append(f"{group}:{name}")
        else:
            sys.exit(f"{group}:{name} states {names or 'no licence'}; add its text by hand")
    result = [
        {"name": group, "version": max(versions, key=lambda v: [int(n) for n in re.findall(r"\d+", v)]), "license": "Apache-2.0", "texts": [apache]}
        for group, versions in projects.items()
    ]
    if protobuf:
        result.append({"name": "Protocol Buffers", "license": "BSD-3-Clause", "texts": [add_text(fetch(PROTOBUF))]})
    result.append({"name": "Hanken Grotesk", "license": "OFL-1.1", "texts": [add_text(fetch(OFL))]})
    result.append({"name": "Material Symbols", "license": "Apache-2.0", "texts": [apache]})
    return sorted(result, key=lambda c: c["name"].lower())


def escaped(module: str) -> str:
    """The module cache writes capitals as "!" and the small letter."""
    return re.sub(r"[A-Z]", lambda m: "!" + m.group().lower(), module)


def engine_components() -> list[dict]:
    go_path = Path(subprocess.run(["go", "env", "GOPATH"], check=True, capture_output=True, text=True).stdout.strip())
    go_root = Path(subprocess.run(["go", "env", "GOROOT"], check=True, capture_output=True, text=True).stdout.strip())
    lines = subprocess.run(["go", "version", "-m", str(ENGINE)], check=True, capture_output=True, text=True).stdout.splitlines()
    result = [{"name": "Go", "version": lines[0].rsplit("go", 1)[1], "license": "BSD-3-Clause", "texts": [add_text((go_root / "LICENSE").read_text())]}]
    modules = []
    for line in lines:
        parts = line.split("\t")
        if len(parts) > 3 and parts[1] == "dep":
            modules.append((parts[2], parts[2], parts[3]))
        elif len(parts) > 3 and parts[1] == "=>":
            modules[-1] = (modules[-1][0], parts[2], parts[3])
    for name, source, version in modules:
        folder = go_path / "pkg/mod" / f"{escaped(source)}@{escaped(version)}"
        files = sorted(p for p in folder.iterdir() if p.is_file() and LICENSE_FILE.match(p.name))
        if not files:
            sys.exit(f"No licence file in {folder}")
        notices = sorted(p for p in folder.iterdir() if p.is_file() and NOTICE_FILE.match(p.name))
        contents = [p.read_text(errors="replace") for p in files]
        kinds = list(dict.fromkeys(kind(text) for text in contents))
        result.append({
            "name": name, "version": version, "license": " / ".join(kinds),
            "texts": [add_text(text) for text in contents + [p.read_text(errors="replace") for p in notices]],
        })
    first = {"github.com/rclone/rclone": 0, "Go": 1}
    return sorted(result, key=lambda c: (first.get(c["name"], 2), c["name"].lower()))


if __name__ == "__main__":
    app, engine = app_components(), engine_components()
    OUT.parent.mkdir(exist_ok=True)
    OUT.write_text(json.dumps({"texts": texts, "app": app, "engine": engine}, ensure_ascii=False, separators=(",", ":")) + "\n")
    print(f"{len(app)} app projects, {len(engine)} engine modules, {len(texts)} texts, {OUT.stat().st_size // 1024} KiB", file=sys.stderr)
