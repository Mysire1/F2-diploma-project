#!/usr/bin/env python3
import json
import sys

import matplotlib

matplotlib.use("Agg")
import matplotlib.pyplot as plt


def series(data, name, label_key="job", scale=1.0):
    start = data["start"]
    for result in data["series"][name]["result"]:
        label = result["metric"].get(label_key) or result["metric"].get("uri") or name
        points = [(float(t) - start, float(v) * scale) for t, v in result["values"] if v not in ("NaN", "+Inf")]
        if points:
            yield label, [p[0] / 60 for p in points], [p[1] for p in points]


def plot(data, name, title, ylabel, out, scale=1.0, threshold=None, label_key="job"):
    fig, ax = plt.subplots(figsize=(8, 4))
    for label, xs, ys in series(data, name, label_key, scale):
        ax.plot(xs, ys, label=label, linewidth=1.2)
    if threshold is not None:
        ax.axhline(threshold, color="red", linestyle="--", linewidth=1, label="поріг вимоги")
    ax.set_title(title)
    ax.set_xlabel("час від початку прогону, хв")
    ax.set_ylabel(ylabel)
    ax.grid(alpha=0.3)
    ax.legend(fontsize=7)
    fig.tight_layout()
    fig.savefig(out, dpi=150)
    plt.close(fig)
    print("written", out)


def main(source, prefix, threshold_ms):
    with open(source) as f:
        data = json.load(f)
    threshold = float(threshold_ms) if threshold_ms else None
    plot(data, "gateway_p95_seconds", "p95 затримки API Gateway", "мс", f"{prefix}-gateway-p95.png", 1000, threshold)
    plot(data, "service_p95_seconds", "p95 затримки сервісу-обробника", "мс", f"{prefix}-service-p95.png", 1000,
         threshold)
    plot(data, "requests_per_second", "Інтенсивність запитів", "запитів/с", f"{prefix}-rps.png")
    plot(data, "process_cpu_usage", "Завантаження CPU процесу (частка ліміту 1 CPU)", "частка", f"{prefix}-cpu.png")
    plot(data, "consumer_lag_max", "Відставання споживачів Kafka", "повідомлень", f"{prefix}-lag.png")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2], sys.argv[3] if len(sys.argv) > 3 else None)
