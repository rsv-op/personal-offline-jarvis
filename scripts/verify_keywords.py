#!/usr/bin/env python3
"""Verify bundled keywords with the model's own SentencePiece BPE; no APK/ZIP patching."""
from pathlib import Path
import sys
import sentencepiece as spm

if len(sys.argv) != 4:
    raise SystemExit("usage: verify_keywords.py MODEL_DIR RAW_KEYWORDS BUNDLED_KEYWORDS")
model_dir, raw_path, bundled_path = map(Path, sys.argv[1:])
processor = spm.SentencePieceProcessor(model_file=str(model_dir / "bpe.model"))
vocabulary = {line.split()[0] for line in (model_dir / "tokens.txt").read_text(encoding="utf-8").splitlines() if line.split()}
expected = []
for raw in raw_path.read_text(encoding="utf-8").splitlines():
    raw = raw.strip()
    if not raw:
        continue
    words = raw.split()
    suffix_start = next((i for i, word in enumerate(words) if word.startswith((":", "#", "@"))), len(words))
    phrase = " ".join(words[:suffix_start])
    pieces = processor.encode_as_pieces(phrase)
    missing = [piece for piece in pieces if piece not in vocabulary]
    if missing:
        raise SystemExit(f"{phrase}: pieces absent from tokens.txt: {missing}")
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
print("Verified four exact BPE triggers: " + ", ".join(labels))
