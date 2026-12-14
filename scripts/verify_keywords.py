#!/usr/bin/env python3
"""Verify keyword tokenization against sherpa-onnx's tokens.txt vocabulary."""
from pathlib import Path
import sys


def read_vocabulary(path: Path) -> set[str]:
    """sherpa tokens.txt is one token and its integer ID per line."""
    vocabulary = set()
    for line in path.read_text(encoding="utf-8").splitlines():
        fields = line.split()
        if fields:
            vocabulary.add(fields[0])
    if not vocabulary:
        raise SystemExit(f"No tokens found in {path}")
    return vocabulary


def greedy_bpe(phrase: str, vocabulary: set[str]) -> list[str]:
    """Segment phrase text by longest vocabulary token, including ▁ word markers."""
    encoded = "".join("▁" + word for word in phrase.split())
    pieces: list[str] = []
    offset = 0
    while offset < len(encoded):
        matches = (token for token in vocabulary if encoded.startswith(token, offset))
        piece = max(matches, key=len, default=None)
        if piece is None:
            raise SystemExit(
                f"{phrase}: no tokens.txt vocabulary match at {encoded[offset:]!r}"
            )
        pieces.append(piece)
        offset += len(piece)
    return pieces


if len(sys.argv) != 4:
    raise SystemExit("usage: verify_keywords.py MODEL_DIR RAW_KEYWORDS BUNDLED_KEYWORDS")
model_dir, raw_path, bundled_path = map(Path, sys.argv[1:])
vocabulary = read_vocabulary(model_dir / "tokens.txt")
expected = []
for raw in raw_path.read_text(encoding="utf-8").splitlines():
    raw = raw.strip()
    if not raw:
        continue
    words = raw.split()
    suffix_start = next(
        (i for i, word in enumerate(words) if word.startswith((":", "#", "@"))),
        len(words),
    )
    phrase = " ".join(words[:suffix_start])
    pieces = greedy_bpe(phrase, vocabulary)
    expected.append(" ".join(pieces + words[suffix_start:]))

actual = bundled_path.read_text(encoding="utf-8").splitlines()
if actual != expected:
    print("BPE keyword mismatch", file=sys.stderr)
    print("expected:\n" + "\n".join(expected), file=sys.stderr)
    print("actual:\n" + "\n".join(actual), file=sys.stderr)
    raise SystemExit(1)
labels = [line.rsplit("@", 1)[-1] for line in actual]
if labels != ["BRUV", "ARE_YOU_THERE", "JARVIS", "UNDERSTAND"]:
    raise SystemExit(f"unexpected trigger allow-list: {labels}")
print("Verified four exact BPE triggers against tokens.txt: " + ", ".join(labels))
