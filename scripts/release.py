#!/usr/bin/env python3
"""准备并发布吒友爱看红果版 Android TV Release。"""

import argparse
import hashlib
import json
import os
import re
from pathlib import Path
import shutil
import subprocess
import sys
import time
from datetime import datetime, timezone

ROOT = Path(__file__).resolve().parents[1]
REPOSITORY = "neta-is-ok/neta-car-hongguo-tv"
APK_PREFIX = "neta-car-hongguo-tv"
GRADLEW = ROOT / "gradlew"
PACKAGE = "com.neta.zhaguotv"
CERTIFICATE = "fc3352df6e04833e9d6a7e509d4d31cf4d1221ae619d813596ff83e95776da92"


def run(*args, capture=False, timeout=None, env=None):
    result = subprocess.run(args, cwd=ROOT, check=True, text=True,
                            capture_output=capture, encoding="utf-8", errors="replace", timeout=timeout, env=env)
    return result.stdout.strip() if capture else ""


def retry(label, operation):
    attempts = int(os.environ.get("RELEASE_RETRIES", "5"))
    delay = int(os.environ.get("RELEASE_RETRY_DELAY", "5"))
    if attempts < 1 or delay < 0:
        raise ValueError("RELEASE_RETRIES 必须大于 0，RELEASE_RETRY_DELAY 不能小于 0")
    for attempt in range(1, attempts + 1):
        try:
            return operation()
        except (subprocess.CalledProcessError, subprocess.TimeoutExpired) as error:
            detail = error.stderr if isinstance(error, subprocess.CalledProcessError) else "请求超时"
            print(f"{label}失败（{attempt}/{attempts}）：{detail or error}", file=sys.stderr)
            if attempt == attempts:
                raise RuntimeError("操作未完成；本地产物和已有草稿保留，可重跑 publish") from error
            time.sleep(delay * attempt)


def write_json(path, data):
    path.write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


def version():
    values = {}
    for line in (ROOT / "version.properties").read_text(encoding="utf-8").splitlines():
        if line and not line.startswith("#") and "=" in line:
            key, value = line.split("=", 1)
            values[key.strip()] = value.strip()
    name, code = values["versionName"], int(values["versionCode"])
    return name, code, f"v{name}-{code}"


def notes_text(path):
    text = path.read_text(encoding="utf-8").strip()
    if not text or len(text) > 16000 or not update_notes(text):
        raise ValueError("公告需包含正文，且不能超过 16000 个字符")
    return text + "\n"


def update_notes(text):
    return [line.removeprefix("- ").replace("**", "") for line in map(str.strip, text.splitlines())
            if line and not line.startswith("#")]


def update_manifest(apk, name, code, min_sdk, text, digest):
    tag = f"v{name}-{code}"
    return {
        "schema": "neta.hongguo.update", "channel": "stable", "variant": "standard",
        "packageName": PACKAGE, "versionName": name, "versionCode": code, "tag": tag,
        "minSdk": min_sdk, "publishedAt": datetime.now(timezone.utc).isoformat(),
        "apk": {
            "url": f"https://github.com/{REPOSITORY}/releases/download/{tag}/{apk.name}",
            "size": apk.stat().st_size, "sha256": digest,
        },
        "notes": update_notes(text),
    }


def verify_apk(apk, name, code):
    aapt2, apksigner = signing_tools()
    badging = run(str(aapt2), "dump", "badging", str(apk), capture=True)
    expected = (f"package: name='{PACKAGE}' versionCode='{code}' versionName='{name}'",
                "application-label:'吒友爱看红果版'")
    if not all(value in badging for value in expected):
        raise ValueError("APK 包名、应用名或版本与 version.properties 不一致")
    signature = run(str(apksigner), "verify", "--print-certs", str(apk), capture=True)
    signers = re.findall(r"(?m)^Signer #\d+ certificate SHA-256 digest: (\S+)", signature)
    if [signer.lower().replace(":", "") for signer in signers] != [CERTIFICATE]:
        raise ValueError("APK 不是吒友爱看红果版正式签名")
    return int(re.search(r"(?m)^(?:minSdkVersion|sdkVersion):'(\d+)'", badging)[1])


def signing_tools():
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    if not sdk:
        raise ValueError("请先配置 ANDROID_HOME 或 ANDROID_SDK_ROOT")
    tools = Path(sdk) / "build-tools" / "35.0.0"
    return tools / "aapt2", tools / "apksigner"


def prepare(notes_path):
    name, code, tag = version()
    notes_path = notes_path.resolve()
    if ROOT not in notes_path.parents:
        raise ValueError("公告文件必须放在项目目录内")
    notes = notes_text(notes_path)
    if run("git", "branch", "--show-current", capture=True) != "main":
        raise ValueError("请在 main 分支准备发布")
    if run("git", "status", "--porcelain", capture=True):
        raise ValueError("请先提交本次源码和版本，确保发布标签对应已构建源码")
    commit = run("git", "rev-parse", "HEAD", capture=True)
    directory = ROOT / "dist" / tag
    plan_path = directory / "release.json"
    apk_name = f"{APK_PREFIX}-{name}-{code}.apk"
    files = (apk_name, "update.json", "update.apk.sha256", "mapping.txt")
    if plan_path.is_file():
        plan = json.loads(plan_path.read_text(encoding="utf-8"))
        if plan["tag"] == tag and plan["commit"] == commit and plan["apk"] == apk_name and all(
            (directory / filename).is_file() for filename in files
        ):
            manifest_path = directory / "update.json"
            manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
            manifest["notes"] = update_notes(notes)
            write_json(manifest_path, manifest)
            (directory / "release-notes.md").write_text(notes, encoding="utf-8")
            print(f"已复用 {tag} 的签名产物并更新说明；确认后执行 publish。")
            return
    if not (ROOT / "keystore.jks").is_file() or not (ROOT / "signing.properties").is_file():
        raise ValueError("缺少根目录 keystore.jks 或 signing.properties")

    core_version = f"{name}-{commit}"
    env = {**os.environ, "ANDROID_HOME": os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or "",
           "HONGGUO_CORE_VERSION": core_version, "VERSION": core_version}
    signing_tools()
    run("bash", "scripts/build_android_binaries.sh", env=env)
    run(str(GRADLEW), "-p", "android", ":app:assembleStandardRelease", "--no-daemon", "--max-workers=1", f"-PreleaseRepository={REPOSITORY}", env=env)
    output = ROOT / "android/app/build/outputs/apk/standard/release"
    metadata = json.loads((output / "output-metadata.json").read_text(encoding="utf-8"))
    source = output / metadata["elements"][0]["outputFile"]
    if not source.is_file():
        raise ValueError(f"找不到构建产物：{source}")
    min_sdk = verify_apk(source, name, code)

    directory.mkdir(parents=True, exist_ok=True)
    apk = directory / apk_name
    shutil.copyfile(source, apk)
    shutil.copyfile(ROOT / "android/app/build/outputs/mapping/standardRelease/mapping.txt", directory / "mapping.txt")
    digest = hashlib.sha256(apk.read_bytes()).hexdigest()
    manifest = update_manifest(apk, name, code, min_sdk, notes, digest)
    write_json(directory / "update.json", manifest)
    (directory / "update.apk.sha256").write_text(f"{digest}  {apk_name}\n", encoding="utf-8")
    (directory / "release-notes.md").write_text(notes, encoding="utf-8")
    write_json(plan_path, {"tag": tag, "commit": commit, "apk": apk_name})
    print(f"准备完成：{directory.relative_to(ROOT)}")
    print("请先把完整公告发给用户确认，再执行 publish。")


def find_release(tag):
    try:
        return json.loads(run("gh", "api", f"repos/{REPOSITORY}/releases/tags/{tag}", capture=True, timeout=300))
    except subprocess.CalledProcessError as error:
        if "HTTP 404" not in (error.stderr or ""):
            raise
    # Drafts are not always returned by the tag endpoint.
    pages = json.loads(run("gh", "api", "--paginate", "--slurp", f"repos/{REPOSITORY}/releases?per_page=100",
                           capture=True, timeout=300))
    return next((release for page in pages for release in page if release["tag_name"] == tag), None)


def publish():
    name, code, tag = version()
    directory = ROOT / "dist" / tag
    plan = json.loads((directory / "release.json").read_text(encoding="utf-8"))
    apk_name = f"{APK_PREFIX}-{name}-{code}.apk"
    if (plan["tag"], plan["apk"]) != (tag, apk_name):
        raise ValueError("发布计划与当前版本不一致，请先执行 prepare")
    files = (apk_name, "update.json", "update.apk.sha256")
    for filename in files:
        if not (directory / filename).is_file():
            raise ValueError(f"缺少发布附件 {filename}，请先执行 prepare")
    notes_path = directory / "release-notes.md"
    title = f"吒友爱看红果版 {name} ({code})"
    print(f"\n{title} · {tag}\n")
    print(notes_path.read_text(encoding="utf-8"))
    if input(f"确认发布以上更新内容，请输入 {tag}：").strip() != tag:
        print("未确认，不推送、不创建 Release。")
        return

    ref = f"refs/tags/{tag}"
    exists = subprocess.run(["git", "show-ref", "--verify", "--quiet", ref], cwd=ROOT).returncode == 0
    if exists:
        if run("git", "rev-parse", ref + "^{commit}", capture=True) != plan["commit"]:
            raise ValueError(f"已有标签 {tag} 指向其他提交，不覆盖")
    else:
        run("git", "tag", "-a", tag, plan["commit"], "-m", title)
    retry("推送发布提交", lambda: run("git", "push", "origin", f"{plan['commit']}:refs/heads/main",
                                      capture=True, timeout=300))
    retry("推送版本标签", lambda: run("git", "push", "origin", ref, capture=True, timeout=300))
    url = f"https://github.com/{REPOSITORY}/releases/tag/{tag}"

    def draft():
        existing = find_release(tag)
        if existing is not None:
            return existing
        run("gh", "release", "create", tag, "--repo", REPOSITORY, "--verify-tag", "--draft",
            "--title", title, "--notes-file", str(notes_path), capture=True, timeout=300)
        return {"draft": True}

    release = retry("创建或接续发布草稿", draft)
    if not release["draft"]:
        print(f"该版本已经发布：{url}")
        return
    for filename in files:
        print(f"上传 {filename}……", flush=True)
        retry(f"上传 {filename}", lambda filename=filename: run(
            "gh", "release", "upload", tag, str(directory / filename), "--repo", REPOSITORY,
            "--clobber", capture=True, timeout=300,
        ))
    retry("公开 Release", lambda: run("gh", "release", "edit", tag, "--repo", REPOSITORY,
                                      "--draft=false", "--latest", "--notes-file", str(notes_path),
                                      capture=True, timeout=300))
    print(f"发布完成：{url}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    prepare_parser = commands.add_parser("prepare", help="本地构建和签名，不执行远端操作")
    prepare_parser.add_argument("--notes", required=True, type=Path)
    commands.add_parser("publish", help="确认公告后推送和上传，附件齐全才公开 Release")
    args = parser.parse_args()
    try:
        if args.command == "prepare":
            prepare(args.notes)
        else:
            publish()
    except (OSError, ValueError, RuntimeError, subprocess.CalledProcessError, EOFError) as error:
        detail = getattr(error, "stderr", None) or error
        print(f"发布未完成：{detail}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
