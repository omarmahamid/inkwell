import pathlib
import sys

SERIES = [("Inkwell", "#257de0"), ("Log4j2 async", "#f47230"), ("Logback async", "#00b894")]
INK = "#191919"
SOFT = "#666666"
RULE = "#e3e3e3"
FONT = "-apple-system, 'Segoe UI', Helvetica, Arial, sans-serif"

THROUGHPUT = {
    "discard sink": {"1": [16.83, 5.02, 4.51], "4": [16.91, 4.95, 5.19], "64": [11.68, 5.40, 4.89]},
    "file sink": {"1": [13.74, 4.53, 3.76], "4": [12.80, 4.79, 3.57], "64": [15.65, 5.02, 3.68]},
}

CALL_TIME = {
    "typical call (p50)": {"1": [84, 833, 833], "4": [458, 750, 1875], "16": [250, 1083, 750], "64": [250, 2042, 1208]},
    "slow call (p99)": {"1": [250, 3000, 3166], "4": [1458, 4667, 8167], "16": [3000, 15500, 20875], "64": [4292, 30250, 44292]},
}

SERVICE_SERIES = [("Inkwell", "#257de0"), ("Logback async", "#00b894"), ("Logback sync", "#f2a600")]

SERVICE = {
    "requests per second": {"0 lines": [58505, 72256, 58422], "10 lines": [56758, 28668, 17947], "50 lines": [49906, 6363, 4044]},
    "slow request (p99)": {"0 lines": [2, 1, 2], "10 lines": [2, 24, 7], "50 lines": [2, 34, 32]},
}

ALLOCATION = {"per logging call": {"1 thread": [24, 80, 376]}}


def text(x, y, body, size=12, fill=INK, anchor="start", weight="400"):
    return f'<text x="{x:.1f}" y="{y:.1f}" font-size="{size}" fill="{fill}" text-anchor="{anchor}" font-weight="{weight}">{body}</text>'


def bar(x, y, width, height, fill):
    r = min(4, height)
    return (f'<path d="M{x:.1f},{y + height:.1f} V{y + r:.1f} Q{x:.1f},{y:.1f} {x + r:.1f},{y:.1f} '
            f'H{x + width - r:.1f} Q{x + width:.1f},{y:.1f} {x + width:.1f},{y + r:.1f} V{y + height:.1f} Z" fill="{fill}"/>')


def nice(top):
    for step in (1, 2, 5, 10, 20, 50, 100, 200, 500, 1000, 2000, 5000, 10000, 20000):
        if top / step <= 5:
            return step
    return top


def label(value):
    if value >= 1000:
        return f"{value:,.0f}"
    return f"{value:g}"


def chart(title, subtitle, unit, panels, group_caption, mark=label, series=SERIES):
    panel_width = 420
    left = 56
    top = 122
    plot_height = 220
    width = left + len(panels) * panel_width + 8
    height = top + plot_height + 66
    out = [f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {width} {height}" font-family="{FONT}" role="img" aria-label="{title}">',
           f'<rect width="{width}" height="{height}" rx="8" fill="#ffffff" stroke="{RULE}"/>',
           text(24, 34, title, 17, INK, weight="600"),
           text(24, 54, subtitle, 12, SOFT)]
    legend_x = 24
    for name, colour in series:
        out.append(f'<rect x="{legend_x}" y="66" width="12" height="12" rx="3" fill="{colour}"/>')
        out.append(text(legend_x + 18, 76.5, name, 12, INK))
        legend_x += 30 + 7 * len(name)
    for index, (panel, groups) in enumerate(panels.items()):
        x0 = left + index * panel_width
        plot_width = panel_width - 60
        peak = max(max(values) for values in groups.values())
        step = nice(peak)
        scale_top = step * -(-peak // step)
        for tick in range(0, int(scale_top / step) + 1):
            value = tick * step
            y = top + plot_height - plot_height * value / scale_top
            out.append(f'<line x1="{x0}" x2="{x0 + plot_width}" y1="{y:.1f}" y2="{y:.1f}" stroke="{RULE}"/>')
            out.append(text(x0 - 8, y + 4, label(value), 11, SOFT, "end"))
        out.append(text(x0, top - 10, f"{panel}, {unit}" if unit else panel, 12, INK, weight="600"))
        group_width = plot_width / len(groups)
        bar_width = min(30, (group_width - 24) / len(series) - 2)
        for g, (group, values) in enumerate(groups.items()):
            start = x0 + g * group_width + (group_width - len(series) * (bar_width + 2)) / 2
            for s, value in enumerate(values):
                h = plot_height * value / scale_top
                x = start + s * (bar_width + 2)
                y = top + plot_height - h
                out.append(bar(x, y, bar_width, h, series[s][1]))
                if s == 0 or len(groups) == 1:
                    out.append(text(x + bar_width, y - 5, mark(value), 11, INK, "end", "600"))
            out.append(text(x0 + g * group_width + group_width / 2, top + plot_height + 18, group, 12, INK, "middle"))
        out.append(f'<line x1="{x0}" x2="{x0 + plot_width}" y1="{top + plot_height}" y2="{top + plot_height}" stroke="{SOFT}"/>')
        if group_caption:
            out.append(text(x0 + plot_width / 2, top + plot_height + 38, group_caption, 11, SOFT, "middle"))
    out.append("</svg>")
    return "\n".join(out) + "\n"


def main():
    target = pathlib.Path(sys.argv[1])
    target.mkdir(parents=True, exist_ok=True)
    (target / "throughput.svg").write_text(chart(
        "Lines written per second", "Median of 3 rounds, higher is better. JDK 25, 10-core laptop, macOS.",
        "million lines/s", THROUGHPUT, "logging threads", lambda value: f"{value:.2f}"))
    (target / "call-time.svg").write_text(chart(
        "Time inside one logging call", "Median of 5 rounds at about 50,000 calls/s, file sink, lower is better.",
        "nanoseconds", CALL_TIME, "logging threads"))
    (target / "service.svg").write_text(chart(
        "A Spring Boot service under HTTP load", "Median of 3 rounds, 32 connections. Left: higher is better. Right: milliseconds, lower is better.",
        "", SERVICE, "log lines written per request", series=SERVICE_SERIES))
    (target / "allocation.svg").write_text(chart(
        "Memory allocated by the caller", "Per logging call, lower is better.",
        "bytes", ALLOCATION, ""))


main()
