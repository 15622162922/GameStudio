"""Check the Git index and, optionally, a freshly built GameStudio debug APK."""

import argparse
import hashlib
import io
import json
from pathlib import Path
import posixpath
import re
import subprocess
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
BUILD = ROOT / "app/build"
BINARY_HASHES = {
    "docs/images/overview.png": "e17cbc5ed91584b8781ba6630e781952a33230f32eb5413ae6e37367fa938b7f",
    "gradle/wrapper/gradle-wrapper.jar": "3b8a25775a69158b5ad2b1d17a80a88dc7b40a352a73eb27d06c612a7ce68e98",
    "app/src/main/assets/material-icons.ttf": "ef149f08bdd2ff09a4e2c8573476b7b0f3fbb15b623954ade59899e7175bedda",
    "app/src/main/res/drawable-nodpi/gamestudio_mark.png": "dad0a783bfb8941fce26f6d7010e60b5de22904dd6db24db9e893e4ce168761f",
}
PLUGINS = {"community.launcher", "community.lightgrid", "community.media", "community.quick"}


def require(condition, message):
    if not condition:
        raise SystemExit(message)


def git(*args):
    return subprocess.check_output(["git", *args], cwd=ROOT)


def check_links(name, text, paths):
    # Local inline links and image sources, evaluated with Git's case-sensitive names.
    links = re.findall(r'\]\(([^)\s]+)\)|<img\s+src="([^"]+)"', text)
    for markdown, image in links:
        target = (markdown or image).split("#", 1)[0]
        if not target or target.startswith(("https://", "mailto:")):
            continue
        path = posixpath.normpath(posixpath.join(posixpath.dirname(name), target))
        require(path in paths or any(p.startswith(path + "/") for p in paths),
                f"Unresolved local link in {name}: {target}")


def check_index():
    paths = {}
    for record in git("ls-files", "--stage", "-z").decode().split("\0"):
        if not record:
            continue
        info, path = record.split("\t", 1)
        mode, oid, stage = info.split()
        require(mode in {"100644", "100755"} and stage == "0", f"Review index entry: {path}")
        paths[path] = oid
    require(len({p.casefold() for p in paths}) == len(paths), "Conflicting paths on Windows")
    require(set(BINARY_HASHES) <= paths.keys(), "A required binary is missing from the index")
    require(git("ls-files", "--stage", "gradlew").startswith(b"100755 "), "Make gradlew executable")
    ignored = git("ls-files", "--cached", "--ignored", "--exclude-per-directory=.gitignore", "-z")
    require(not ignored, f"Tracked files match ignore rules: {ignored!r}")
    batch = subprocess.check_output(["git", "cat-file", "--batch"], cwd=ROOT,
                                    input="".join(f"{oid}\n" for oid in paths.values()).encode())
    stream = io.BytesIO(batch)
    for name, oid in paths.items():
        actual, kind, size = stream.readline().decode().split()
        require(actual == oid and kind == "blob", f"Expected blob for {name}")
        data = stream.read(int(size))
        require(stream.read(1) == b"\n", "Incomplete Git response")
        if name in BINARY_HASHES:
            require(hashlib.sha256(data).hexdigest() == BINARY_HASHES[name], f"Check source of {name}")
            continue
        require(b"\x00" not in data, f"Unreviewed binary: {name}")
        text = data.decode("utf-8")
        if name.endswith(".md"):
            check_links(name, text, paths)
        require(not re.search(r"(?i)\b[a-z]:[\\/](?:users|datas|android|temp)[\\/]", text),
                f"Local absolute path in {name}")
        require(not re.search(r"-----BEGIN [A-Z ]*PRIVATE KEY-----", text), f"Private key in {name}")
    print(f"Index: {len(paths)} paths, {len(BINARY_HASHES)} pinned binaries")


def check_build():
    generated = BUILD / "generated/examples/plugins"
    api = BUILD / "generated/ort/onnxruntime-api.jar"
    require(hashlib.sha256(api.read_bytes()).hexdigest() ==
            "65e2e2d76d672253aaf0792a06c71cc40d09b0e2e251ccf925bee7175b91a1b0",
            "Unexpected ONNX Java library")
    expected = {f"assets/plugins/{name}.hplugin" for name in PLUGINS}
    with ZipFile(BUILD / "outputs/apk/debug/app-debug.apk") as apk:
        bundled = {p for p in apk.namelist() if p.endswith(".hplugin")}
        require(bundled == expected, "Unexpected set of bundled examples")
        require(not any(p.endswith((".onnx", ".spv")) or
                        p.startswith(("assets/upscale/", "assets/interpolation/", "assets/lsfg-shaders/")) or
                        Path(p).name.startswith(("libQnn", "libframeprobe", "liblsfgprobe", "libonnxruntime"))
                        for p in apk.namelist()), "Optional engine files were bundled")
        for plugin in sorted(PLUGINS):
            raw = (generated / (plugin + ".hplugin")).read_bytes()
            require(raw == apk.read("assets/plugins/" + plugin + ".hplugin"), f"Stale APK: {plugin}")
            folder = ROOT / "samples/plugins" / plugin
            source = {p.relative_to(folder).as_posix(): p.read_bytes()
                      for p in folder.rglob("*") if p.is_file()}
            with ZipFile(io.BytesIO(raw)) as archive:
                require(sorted(archive.namelist()) == sorted(source), f"Wrong contents: {plugin}")
                for path, data in source.items():
                    require(data == archive.read(path), f"Stale file: {plugin}/{path}")
            manifest = json.loads(source["manifest.json"])
            require(manifest["pluginId"] == plugin, f"Incorrect ID: {plugin}")
            print(plugin, manifest["version"], hashlib.sha256(raw).hexdigest())


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", action="store_true", help="Also check assembleDebug outputs")
    args = parser.parse_args()
    check_index()
    if args.apk:
        check_build()
