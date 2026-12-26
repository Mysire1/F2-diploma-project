#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/.."
out=build/thesis
pandoc_image=pandoc/core:3.14.0
mermaid_image=minlag/mermaid-cli:12.0.1

mkdir -p "$out/diagrams"
python3 tools/thesis/prepare.py extract "$out"

docker run --rm -u "$(id -u):$(id -g)" --shm-size=1g -e HOME=/tmp -v "$PWD/$out:/data" -w /data \
    --entrypoint sh "$mermaid_image" -c 'ls diagrams/*.mmd | xargs -P 3 -I{} node \
    /home/mermaidcli/node_modules/@mermaid-js/mermaid-cli/src/cli.js -p /puppeteer-config.json -i {} -o {}.png -s 2 -b white -q'

python3 tools/thesis/prepare.py assemble "$out"
python3 tools/thesis/reference.py "$out/reference.docx" "$pandoc_image"

docker run --rm -u "$(id -u):$(id -g)" -v "$PWD:/repo" -w "/repo/$out" "$pandoc_image" \
    thesis.md -f markdown-implicit_figures-tex_math_dollars-raw_tex -t docx \
    --lua-filter=/repo/tools/thesis/format.lua --reference-doc=reference.docx \
    --toc --toc-depth=3 -M toc-title="ЗМІСТ" -o F2_Diploma_Сможевських.docx

echo "$out/F2_Diploma_Сможевських.docx"
