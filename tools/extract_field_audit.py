# As Above, So Below. As Within, So Without.
# The Future Dictates the Past and the Past is Always Present.

"""Turn the field-audit HTML into a Markdown checklist.

The audit ships as a single rendered HTML page; this tool extracts the
machine-useful register (id, priority, area, patch, title, body) so a work
branch can track which findings are implemented. Read-only: it never edits
the blueprint.
"""

import argparse
from html.parser import HTMLParser
from pathlib import Path


class _AuditParser(HTMLParser):
    """Collects each <details class="issue" id="HD-nn"> block as text."""

    def __init__(self):
        super().__init__()
        self.findings = []
        self._current = None
        self._depth = 0
        self._in_summary = False
        self._in_small = False
        self._in_tag = False
        self._text = []
        self._small_text = []

    def handle_starttag(self, tag, attrs):
        attrs = dict(attrs)
        if tag == "details" and "issue" in attrs.get("class", "").split():
            self._current = {
                "id": attrs.get("id", ""),
                "priority": attrs.get("data-pr", ""),
                "area": attrs.get("data-area", ""),
                "patch": attrs.get("data-cover", ""),
                "title": "",
                "body": [],
            }
            self._depth = 1
            return
        if self._current is None:
            return
        if tag == "details":
            self._depth += 1
        elif tag == "summary":
            self._in_summary = True
            self._text = []
        elif tag == "span":
            classes = attrs.get("class", "").split()
            if "tag" in classes:
                self._in_tag = True
            elif self._in_summary:
                self._in_small = False
        elif tag == "small" and self._in_summary:
            self._in_small = True
            self._small_text = []
        elif tag == "p":
            self._text = []

    def handle_endtag(self, tag):
        if self._current is None:
            return
        if tag == "details":
            self._depth -= 1
            if self._depth == 0:
                self.findings.append(self._current)
                self._current = None
        elif tag == "span" and self._in_tag:
            self._in_tag = False
        elif tag == "small" and self._in_small:
            self._in_small = False
            self._current["meta"] = _clean("".join(self._small_text))
        elif tag == "summary" and self._in_summary:
            self._in_summary = False
            self._current["title"] = _clean("".join(self._text))
        elif tag == "p":
            text = _clean("".join(self._text))
            if text:
                self._current["body"].append(text)
            self._text = []

    def handle_data(self, data):
        if self._current is None:
            return
        if self._in_tag:
            return
        if self._in_small:
            self._small_text.append(data)
        else:
            self._text.append(data)


def _clean(text):
    return " ".join(text.split())


def parse_audit(html):
    """Return the finding register as a list of dicts, in document order."""
    parser = _AuditParser()
    parser.feed(html)
    return parser.findings


def render_checklist(findings):
    lines = ["# Field audit checklist", ""]
    for f in findings:
        lines.append(f"- [ ] **{f['id']}** ({f['priority']}, {f['area']}, patch: {f['patch']}) - {f['title']}")
    lines.append("")
    return "\n".join(lines)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--blueprint", type=Path, default=Path("blueprints/HuntingDog_Audit.html"))
    parser.add_argument("--output", type=Path, default=Path("artifacts/field-audit-checklist.md"))
    parser.add_argument("--format", choices=("checklist", "json"), default="checklist")
    args = parser.parse_args()
    findings = parse_audit(args.blueprint.read_text(encoding="utf-8"))
    if not findings:
        raise SystemExit(f"No findings parsed from {args.blueprint}")
    if args.format == "json":
        import json
        content = json.dumps(findings, indent=2)
    else:
        content = render_checklist(findings)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(content, encoding="utf-8")
    print(f"{len(findings)} findings -> {args.output}")


if __name__ == "__main__":
    main()
