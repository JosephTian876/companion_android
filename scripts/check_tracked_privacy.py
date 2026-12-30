#!/usr/bin/env python3
"""Scan all git-tracked files for accidental secrets, local paths, private IPs, and sensitive artifacts."""

from __future__ import annotations

import argparse
import re
import subprocess
import sys
from pathlib import Path

FORBIDDEN_DIR_PREFIXES = ("releases/", "dist/", "release-signing/")
FORBIDDEN_EXACT_NAMES = {
    "keystore.properties",
    "secrets.properties",
    "local.properties",
    "report.md",
}
FORBIDDEN_EXACT_PATHS = {"docs/handoff.md"}
FORBIDDEN_SUFFIXES = (
    ".keystore",
    ".jks",
    ".p12",
    ".pem",
    ".key",
    ".db",
    ".sqlite",
    ".sqlite3",
    ".sqlite-wal",
    ".sqlite-shm",
    ".apk",
    ".aab",
    ".orig",
    ".bak",
    "_summary.md",
)
ALLOWED_ENV_NAMES = {".env.example", ".env.template", ".env.sample"}

SECRET_RE = re.compile(
    r"(?:sk-proj-[A-Za-z0-9_-]{16,}|sk-[A-Za-z0-9]{20,}|AIzaSy[0-9A-Za-z_-]{20,}"
    r"|ghp_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|abk_[A-Za-z0-9_-]{16,}"
    r"|-----BEGIN (?:RSA |EC |DSA |OPENSSH |PGP )?PRIVATE KEY-----)"
)
LOCAL_PATH_RE = re.compile(
    r"(?i)(?:(?<![A-Za-z0-9_])[C-Z]:[\\/]+(?:Users|Documents|Desktop|Work[A-Za-z0-9_-]*"
    r"|Projects|Dev[A-Za-z0-9_-]*|Temp)[\\/]"
    r"|(?<![A-Za-z0-9._/-])/(?:Users|home)/(?!runner/|user/)[A-Za-z0-9._-]+/)"
)
PRIVATE_IP_RE = re.compile(
    r"\b(?:10\.\d{1,3}\.\d{1,3}\.\d{1,3}"
    r"|172\.(?:1[6-9]|2\d|3[01])\.\d{1,3}\.\d{1,3}"
    r"|192\.168\.\d{1,3}\.\d{1,3}"
    r"|100\.(?:6[4-9]|[7-9]\d|1[01]\d|12[0-7])\.\d{1,3}\.\d{1,3})\b"
)
ALLOWED_DOC_IPS = {
    "10.0.0.0",
    "10.0.0.1",
    "10.0.2.2",
    "172.16.0.0",
    "172.31.255.255",
    "192.168.0.0",
    "192.168.1.1",
    "192.168.1.5",
    "192.168.1.10",
    "192.168.1.256",
    "192.168.1.999",
    "100.64.0.0",
    "100.64.0.1",
    "100.64.1.2",
    "100.127.255.255",
}
HYGIENE_TEST_PATH = "app/src/test/java/com/companion/space/feature/DesignAndHygieneTest.kt"
HYGIENE_SELFTEST_RE = re.compile(r"containsForbidden(?:Secret|WindowsDrivePath|PrivateIp)\(")


def check_forbidden_path(rel_path: str) -> str | None:
    norm = rel_path.replace("\\", "/")
    low = norm.lower()
    name = low.rsplit("/", 1)[-1]
    if low.startswith(FORBIDDEN_DIR_PREFIXES):
        return f"forbidden tracked directory artifact: {norm}"
    if low in FORBIDDEN_EXACT_PATHS or name in FORBIDDEN_EXACT_NAMES:
        return f"forbidden tracked sensitive/temporary file: {norm}"
    if (name == ".env" or name.startswith(".env.")) and name not in ALLOWED_ENV_NAMES:
        return f"forbidden tracked environment file: {norm}"
    if name.endswith(FORBIDDEN_SUFFIXES):
        return f"forbidden tracked artifact/secret extension: {norm}"
    return None


def scan_text(rel_path: str, text: str) -> list[str]:
    norm = rel_path.replace("\\", "/")
    is_test = norm.startswith(("app/src/test/", "app/src/androidTest/"))
    findings: list[str] = []
    for lineno, line in enumerate(text.splitlines(), 1):
        if norm == HYGIENE_TEST_PATH and HYGIENE_SELFTEST_RE.search(line):
            continue
        if SECRET_RE.search(line):
            findings.append(f"{norm}:{lineno}: potential secret/private key detected")
        if LOCAL_PATH_RE.search(line):
            findings.append(f"{norm}:{lineno}: hardcoded local machine path detected")
        if not is_test:
            bad_ips = [m.group(0) for m in PRIVATE_IP_RE.finditer(line) if m.group(0) not in ALLOWED_DOC_IPS]
            if bad_ips:
                findings.append(f"{norm}:{lineno}: non-placeholder private/Tailscale IP ({bad_ips[0]})")
    return findings


def run_selftest() -> int:
    bad_paths = [
        "signing/prod.keystore",
        "release.jks",
        "keystore.properties",
        "releases/v1.2.0/app.apk",
        ".env",
        ".env.local",
        "data/companion.db",
        "WORK_SUMMARY.md",
        "REPORT.md",
    ]
    for p in bad_paths:
        assert check_forbidden_path(p) is not None, f"missed forbidden path: {p}"
    for p in ("app/build.gradle.kts", "README.md", "scripts/check_tracked_privacy.py", ".env.example"):
        assert check_forbidden_path(p) is None, f"false positive path: {p}"

    bad_lines = [
        ("README.md", "key = " + "sk-" + "proj-" + "AbCdEfGhIjKlMnOpQrStUv"),
        ("README.md", "key = " + "AIza" + "SyDummyKey1234567890abcdef12345"),
        ("README.md", "tok = " + "ghp_" + "1234567890abcdefghij1234567890"),
        ("README.md", "tok = " + "github_" + "pat_1234567890abcdefghij1234"),
        ("README.md", "tok = " + "abk_" + "1234567890abcdefghij"),
        ("README.md", "-----BEGIN " + "RSA PRIVATE KEY-----"),
        ("README.md", "path = " + "C:\\" + "Users\\alice\\repo"),
        ("README.md", "path = " + "E:\\" + "DevWorkspace\\repo"),
        ("README.md", "path = /" + "Users/alice/workspace"),
        ("README.md", "url = http://" + "100.64." + "12.34:6322"),
        ("README.md", "url = http://" + "192.168." + "42.99:6322"),
        ("README.md", "url = http://" + "10.20." + "30.40:6322"),
        ("app/src/test/java/FooTest.kt", "tok = " + "ghp_" + "1234567890abcdefghij1234567890"),
    ]
    for path, sample in bad_lines:
        assert scan_text(path, sample), f"missed content violation in {path}"

    safe_lines = [
        ("README.md", "Example LAN http://192.168.1.10:6322 and Tailscale 100.64.0.1"),
        ("README.md", "RFC 5737 docs: 192.0.2.10, 198.51.100.42, 203.0.113.7"),
        ("app/src/test/java/NetTest.kt", "val testIp = \"" + "100.64." + "12.34\""),
    ]
    for path, sample in safe_lines:
        assert not scan_text(path, sample), f"false positive in {path}: {sample}"

    print("SELFTEST OK: all privacy & sensitive artifact detectors verified.")
    return 0


def scan_repo() -> int:
    root = Path(
        subprocess.check_output(["git", "rev-parse", "--show-toplevel"], text=True).strip()
    )
    raw_list = subprocess.check_output(["git", "ls-files", "-z"], cwd=root)
    tracked = [p for p in raw_list.decode("utf-8").split("\0") if p]

    violations: list[str] = []
    for rel_path in tracked:
        path_err = check_forbidden_path(rel_path)
        if path_err:
            violations.append(path_err)
            continue
        file_path = root / rel_path
        if not file_path.is_file():
            continue
        raw = file_path.read_bytes()
        if b"\x00" in raw:
            continue
        violations.extend(scan_text(rel_path, raw.decode("utf-8", errors="replace")))

    if violations:
        print(f"FAILED: {len(violations)} privacy/artifact violation(s) detected:", file=sys.stderr)
        for item in violations:
            print(f"  - {item}", file=sys.stderr)
        return 1

    print(f"OK: scanned {len(tracked)} tracked files, 0 privacy/artifact violations.")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description="Check git-tracked files for privacy and artifact leaks.")
    parser.add_argument("--selftest", action="store_true", help="Run built-in anti-false-negative self-test.")
    args = parser.parse_args()
    return run_selftest() if args.selftest else scan_repo()


if __name__ == "__main__":
    raise SystemExit(main())
