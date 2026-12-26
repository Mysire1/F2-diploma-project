#!/usr/bin/env python3
import os
import re
import struct
import sys

CHAPTERS = ["0_abbreviations", "0_intro", "1_analysis", "2_design", "3_implementation", "4_conclusions",
            "5_references"]
LISTINGS = [
    ("MatchingEngine.java", "src/matching-core/src/main/java/chnu/edu/matching/MatchingEngine.java", "java"),
    ("reserve.lua", "src/campaign-service/src/main/resources/redis/reserve.lua", "lua"),
    ("LargestRemainderDistribution.java",
     "src/distribution-service/src/main/java/chnu/edu/distribution/domain/LargestRemainderDistribution.java", "java"),
]
MERMAID = re.compile(r"^```mermaid\n(.*?)^```$", re.S | re.M)
IMAGE = re.compile(r"!\[([^\]]*)\]\(([^)]+)\)")
MAX_WIDTH_CM = 16.5
MAX_HEIGHT_CM = 20.0


def read(path):
    with open(path, encoding="utf-8") as f:
        return f.read()


def chapters():
    texts = []
    for name in CHAPTERS:
        text = read(f"docs/{name}.md")
        if name == "1_analysis":
            text = text.split("## Список використаних джерел до розділу 1")[0]
        texts.append(re.sub(r'^<a name="[^"]*"></a>\n', "", text, flags=re.M).strip())
    report = re.sub(r"^# .*$", "# ДОДАТОК А. ЗВІТ ВЕРИФІКАЦІЇ ВИМОГ", read("docs/test-report.md"), count=1, flags=re.M)
    texts.append(report.strip())
    texts.append("# ДОДАТОК Б. КОНТРАКТ API\n\n```yaml\n" + read("docs/api/openapi.yaml").rstrip() + "\n```")
    listings = ["# ДОДАТОК В. ФРАГМЕНТИ КОДУ"]
    for title, path, language in LISTINGS:
        listings.append(f"## {title}\n\n```{language}\n{read(path).rstrip()}\n```")
    texts.append("\n\n".join(listings))
    return "\n\n".join(texts) + "\n"


def sized(path, target):
    with open(path, "rb") as f:
        header = f.read(24)
    width, height = struct.unpack(">II", header[16:24])
    scale = min(MAX_WIDTH_CM / width, MAX_HEIGHT_CM / height, 2.54 / 192)
    return f"![]({target}){{width={width * scale:.2f}cm}}"


def extract(out):
    diagrams = MERMAID.findall(chapters())
    for number, diagram in enumerate(diagrams, 1):
        with open(os.path.join(out, f"diagrams/diagram-{number:02d}.mmd"), "w", encoding="utf-8") as f:
            f.write(diagram)
    print(len(diagrams), "diagrams")


def assemble(out):
    counter = iter(range(1, 1000))

    def diagram(_):
        name = f"diagrams/diagram-{next(counter):02d}.mmd.png"
        return sized(os.path.join(out, name), name)

    def image(match):
        target = match.group(2)
        if target.startswith("diagrams/"):
            return match.group(0)
        path = os.path.normpath(os.path.join("docs", target))
        if not os.path.exists(path):
            print("missing image:", path, file=sys.stderr)
            return f"[Відсутнє зображення: {path}]"
        return sized(path, "/repo/" + path)

    text = IMAGE.sub(image, chapters())
    text = MERMAID.sub(diagram, text)
    with open(os.path.join(out, "thesis.md"), "w", encoding="utf-8") as f:
        f.write(text)


if __name__ == "__main__":
    {"extract": extract, "assemble": assemble}[sys.argv[1]](sys.argv[2])
