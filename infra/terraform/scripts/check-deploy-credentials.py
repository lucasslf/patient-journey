#!/usr/bin/env python3
"""H7 guard: build code must never run with AWS credentials.

Fails if any job in .github/workflows/deploy.yml both (a) runs a build
command (mvn package, npm ci/build, docker build) and (b) can obtain AWS
credentials (configure-aws-credentials, role-to-assume, id-token: write).
Also fails if the top-level permissions grant id-token (it must be scoped
per credentialed job) or if a credentialed job lacks an environment gate.
Textual on purpose: CI has no PyYAML guarantee in this job.
"""
import re
import sys

path = ".github/workflows/deploy.yml"
text = open(path).read()
lines = text.splitlines()

# Top-level permissions block (before env:/jobs:) must not grant id-token.
head = text.split("\njobs:", 1)[0]
perm_block = head.split("permissions:", 1)[-1] if "permissions:" in head else ""
if "id-token" in perm_block:
    print("top-level permissions must not grant id-token")
    sys.exit(1)

# Split jobs: two-space indent keys under jobs:.
jobs = {}
current = None
in_jobs = False
for line in lines:
    if line == "jobs:":
        in_jobs = True
        continue
    if not in_jobs:
        continue
    m = re.match(r"^  ([a-z0-9-]+):\s*$", line)
    if m:
        current = m.group(1)
        jobs[current] = []
    elif current:
        jobs[current].append(line)

BUILD = ("mvn ", "npm ci", "npm run build", "docker build")
CRED = ("configure-aws-credentials", "role-to-assume", "id-token: write")
failed = False
for name, body_lines in jobs.items():
    body = "\n".join(body_lines)
    builds = [b for b in BUILD if b in body]
    creds = [c for c in CRED if c in body]
    if builds and creds:
        print(f"job {name}: build {builds} with credentials {creds}")
        failed = True
    if creds and "environment:" not in body:
        print(f"job {name}: credentialed without environment gate")
        failed = True
if failed:
    sys.exit(1)
print(f"Deploy credential isolation OK ({len(jobs)} jobs).")
