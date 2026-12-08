#!/usr/bin/env python3
"""Fail if a CloudFront-* header appears in a legacy forwarded_values block.

AWS rejects CloudFront-added headers (e.g. CloudFront-Viewer-Address) in
the legacy forwarded_values header whitelist with InvalidArgument at
UpdateDistribution time. That failure mode took staging down on
2026-12-08: the same terraform apply had already destroyed the ECS
api/web services before CloudFront rejected the update, and the deploy
jobs that recreate them were skipped. CloudFront-* headers belong in an
origin request policy (allViewerAndWhitelistCloudFront), never in
forwarded_values. `terraform validate` cannot catch this; this guard can.
"""

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
HEADER = re.compile(r'"(CloudFront-[^"]+)"', re.IGNORECASE)


def forwarded_value_blocks(text):
    """Yield (start_line, block_text) for each forwarded_values block."""
    for match in re.finditer(r"forwarded_values\s*\{", text):
        depth = 1
        i = match.end()
        while i < len(text) and depth:
            if text[i] == "{":
                depth += 1
            elif text[i] == "}":
                depth -= 1
            i += 1
        yield text.count("\n", 0, match.start()) + 1, text[match.start() : i]


def main():
    failures = []
    for path in sorted(ROOT.rglob("*.tf")):
        if ".terraform" in path.parts:
            continue
        text = path.read_text(encoding="utf-8")
        for line, block in forwarded_value_blocks(text):
            for header in HEADER.findall(block):
                failures.append(
                    f"{path.relative_to(ROOT)}:{line}: {header} in "
                    "forwarded_values; use an origin request policy "
                    "(allViewerAndWhitelistCloudFront) instead"
                )
    if failures:
        print("\n".join(failures), file=sys.stderr)
        return 1
    print("OK: no CloudFront-* headers in forwarded_values blocks")
    return 0


if __name__ == "__main__":
    sys.exit(main())
