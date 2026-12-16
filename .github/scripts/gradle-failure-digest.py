#!/usr/bin/env python3
"""Emit concise Gradle failure annotations and a PR-comment-ready summary."""
import pathlib
import re
import sys

log_path = pathlib.Path(sys.argv[1])
summary_path = pathlib.Path(sys.argv[2])
if not log_path.is_file():
    summary_path.write_text(f"Gradle log not found: {log_path}\n", encoding="utf-8")
    print(f"::error title=Gradle failure::Gradle log not found: {log_path}")
    raise SystemExit(0)

pattern = re.compile(r"\bFAILED\b|What went wrong:|^\s*Caused by:")
lines = [line.rstrip() for line in log_path.read_text(errors="replace").splitlines() if pattern.search(line)]
if not lines:
    lines = ["No FAILED, What went wrong, or Caused by lines found in the Gradle log."]

summary = "Gradle failure summary\n\n" + "\n".join(f"- {line}" for line in lines[:100])
summary_path.write_text(summary[:60_000] + "\n", encoding="utf-8")
for line in lines[:100]:
    message = line.replace("%", "%25").replace("\r", "").replace("\n", "%0A")
    print(f"::error title=Gradle failure::{message[:3_800]}")
