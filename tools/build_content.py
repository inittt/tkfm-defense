#!/usr/bin/env python3
"""텐카푸마 Defense: 파일 하나짜리 게임(web/index.html)을 앱·업데이트용으로 나눈다.

  python3 tools/build_content.py              # dist/content 만들기
  python3 tools/build_content.py --publish    # + update/ 폴더(서버가 읽는 곳)에 반영

나눈 결과 (dist/content):
  index.html                  게임 코드 (그림은 아래 파일을 경로로 불러옴)
  data/sprites/<이름>.webp     캐릭터 그림 (캐릭터별 파일 → 바뀐 캐릭터만 다시 받음)
  data/walls/<번호>.jpg        메인화면 배경
  manifest.json               build·version·파일별 sha256

게임 버전은 web/index.html 안의 GAME_VERSION / GAME_BUILD 값을 그대로 쓴다.
apk 정보(앱 버전)는 android/AndroidManifest.xml 에서 읽는다.
"""
import argparse
import base64
import hashlib
import json
import os
import re
import shutil
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "web", "index.html")
DIST = os.path.join(ROOT, "dist", "content")
UPDATE = os.path.join(ROOT, "update")
ANDROID_MANIFEST = os.path.join(ROOT, "android", "AndroidManifest.xml")
RELEASES = "https://github.com/inittt/tkfm-defense/releases/latest"

EXT = {"image/webp": "webp", "image/jpeg": "jpg", "image/png": "png"}


def data_url_to_bytes(url):
    m = re.match(r"^data:([\w/+.-]+);base64,(.*)$", url, re.S)
    if not m:
        raise ValueError("data URL이 아닙니다: " + url[:40])
    return m.group(1), base64.b64decode(m.group(2))


def safe_name(key):
    """한글 키 → 파일 이름 (글자 그대로 쓰지 않고 UTF-8 16진수: 어느 기기·서버에서도 안전, 같은 키는 항상 같은 이름)"""
    return key.encode("utf-8").hex()


def sha256(b):
    return hashlib.sha256(b).hexdigest()


def read_versions(html):
    v = re.search(r"const GAME_VERSION = '([^']+)'", html)
    b = re.search(r"const GAME_BUILD = (\d+);", html)
    if not v or not b:
        sys.exit("web/index.html 에서 GAME_VERSION / GAME_BUILD 를 찾지 못했습니다")
    return v.group(1), int(b.group(1))


def read_apk():
    x = open(ANDROID_MANIFEST, encoding="utf-8").read()
    code = int(re.search(r'android:versionCode="(\d+)"', x).group(1))
    name = re.search(r'android:versionName="([^"]+)"', x).group(1)
    return code, name


def build():
    html = open(SRC, encoding="utf-8").read()
    version, build_no = read_versions(html)
    lines = html.split("\n")
    out_files = {}  # 경로 → bytes

    for i, line in enumerate(lines):
        if line.startswith("window.SPRITE_DATA = "):
            data = json.loads(line[len("window.SPRITE_DATA = "):].rstrip().rstrip(";"))
            for key, sp in data.items():
                mime, raw = data_url_to_bytes(sp["src"])
                path = f"data/sprites/{safe_name(key)}.{EXT[mime]}"
                out_files[path] = raw
                sp["src"] = path
            lines[i] = "window.SPRITE_DATA = " + json.dumps(data, ensure_ascii=False) + ";"
        elif line.startswith("window.WALL_DATA = "):
            data = json.loads(line[len("window.WALL_DATA = "):].rstrip().rstrip(";"))
            for key in list(data):
                mime, raw = data_url_to_bytes(data[key])
                path = f"data/walls/{safe_name(key)}.{EXT[mime]}"
                out_files[path] = raw
                data[key] = path
            lines[i] = "window.WALL_DATA = " + json.dumps(data, ensure_ascii=False) + ";"
    if not any(p.startswith("data/sprites/") for p in out_files):
        sys.exit("SPRITE_DATA 줄을 찾지 못했습니다")
    out_files["index.html"] = "\n".join(lines).encode("utf-8")

    if os.path.exists(DIST):
        shutil.rmtree(DIST)
    for path, raw in out_files.items():
        full = os.path.join(DIST, path)
        os.makedirs(os.path.dirname(full), exist_ok=True)
        with open(full, "wb") as f:
            f.write(raw)

    apk_code, apk_name = read_apk()
    manifest = {
        "build": build_no,
        "version": version,
        "minApk": 2,  # 업데이트 기능이 들어간 첫 앱 (v1.1.0). 1.0.0 앱은 내용 업데이트를 못 받음
        "apk": {"code": apk_code, "name": apk_name, "url": RELEASES + "/download/TenkafumaDefense.apk"},  # 새 앱 받기: 최신 Release의 apk 바로 다운로드
        "files": {p: {"sha256": sha256(b), "size": len(b)} for p, b in sorted(out_files.items())},
    }
    with open(os.path.join(DIST, "manifest.json"), "w", encoding="utf-8") as f:
        json.dump(manifest, f, ensure_ascii=False, indent=1)
    code_size = len(out_files["index.html"])
    total = sum(len(b) for b in out_files.values())
    print(f"dist/content: v{version} (build {build_no}), 파일 {len(out_files)}개, 코드 {code_size:,} B, 전체 {total:,} B")
    return manifest


def publish(manifest):
    """update/ 폴더를 이번 결과로 교체 (서버는 GitHub의 update/manifest.json 과 update/files/ 를 읽음)"""
    old = os.path.join(UPDATE, "manifest.json")
    prev = None
    if os.path.exists(old):
        prev = json.load(open(old, encoding="utf-8"))
        if manifest["build"] <= prev.get("build", -1):
            sys.exit(f"GAME_BUILD({manifest['build']})가 서버에 올라간 build({prev.get('build')})보다 커야 합니다")
    # 계정 서버가 받아 주는 게임 코드: 이번 것과 바로 이전 것 (업데이트를 아직 적용하지 않은 앱도 동기화되게)
    hist = [{"build": manifest["build"], "sha256": manifest["files"]["index.html"]["sha256"]}]
    if prev and "index.html" in prev.get("files", {}):
        hist.append({"build": prev["build"], "sha256": prev["files"]["index.html"]["sha256"]})
    manifest = dict(manifest, indexHistory=hist)
    files_dir = os.path.join(UPDATE, "files")
    if os.path.exists(files_dir):
        shutil.rmtree(files_dir)
    for path in manifest["files"]:
        dst = os.path.join(files_dir, path)
        os.makedirs(os.path.dirname(dst), exist_ok=True)
        shutil.copyfile(os.path.join(DIST, path), dst)
    with open(old, "w", encoding="utf-8") as f:
        json.dump(manifest, f, ensure_ascii=False, indent=1)
    print(f"update/: build {manifest['build']} 반영 (커밋·푸시하면 최대 60초 안에 사용자에게 적용)")


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("--publish", action="store_true", help="update/ 폴더에도 반영")
    a = ap.parse_args()
    m = build()
    if a.publish:
        publish(m)
