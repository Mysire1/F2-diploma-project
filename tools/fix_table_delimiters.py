"""Нормалізує рядки-роздільники таблиць Markdown: |---|---| -> | --- | --- |."""
import pathlib
import re
import sys

DELIM = re.compile(r"^\s*\|(\s*:?-{3,}:?\s*\|)+\s*$")

for path in map(pathlib.Path, sys.argv[1:]):
    lines = path.read_text(encoding="utf-8").split("\n")
    changed = False
    in_code = False
    for i, line in enumerate(lines):
        if line.lstrip().startswith("```"):
            in_code = not in_code
        if in_code or not DELIM.match(line):
            continue
        cells = [c.strip() for c in line.strip().strip("|").split("|")]
        fixed = "| " + " | ".join(cells) + " |"
        if fixed != line:
            lines[i] = fixed
            changed = True
    if changed:
        path.write_text("\n".join(lines), encoding="utf-8")
        print(f"fixed: {path}")
