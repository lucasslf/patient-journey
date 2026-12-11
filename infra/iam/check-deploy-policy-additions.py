#!/usr/bin/env python3
"""Guard deploy-role policy additions: exact Sids, actions AND resources.

M18: the old guard checked Sids/wildcard actions only, so a statement could
silently widen its Resource to "*". Each Sid below pins the exact action
set and resource set; "*" is allowed only for the listed actions that AWS
does not support resource-level permissions for.
"""
import json
import sys
from pathlib import Path

EXPECTED = {
    "BedrockDataRetention": (
        {"bedrock:PutAccountDataRetention", "bedrock:GetAccountDataRetention"},
        {"*"},  # account-level API, no resource ARN exists
    ),
    "LambdaEventSourceMappings": (
        {
            "lambda:CreateEventSourceMapping",
            "lambda:GetEventSourceMapping",
            "lambda:UpdateEventSourceMapping",
            "lambda:DeleteEventSourceMapping",
            "lambda:TagResource",
            "lambda:UntagResource",
            "lambda:ListTags",
        },
        {"arn:aws:lambda:sa-east-1:<AWS_ACCOUNT_ID>:event-source-mapping:*"},
    ),
    "CloudFrontOriginRequestPolicies": (
        {
            "cloudfront:CreateOriginRequestPolicy",
            "cloudfront:GetOriginRequestPolicy",
            "cloudfront:UpdateOriginRequestPolicy",
            "cloudfront:DeleteOriginRequestPolicy",
        },
        {"arn:aws:cloudfront::<AWS_ACCOUNT_ID>:origin-request-policy/*"},
    ),
    "CloudFrontListOriginRequestPolicies": (
        {"cloudfront:ListOriginRequestPolicies"},
        {"*"},  # List* has no resource-level permission
    ),
    "LambdaLogGroups": (
        {
            "logs:CreateLogGroup",
            "logs:PutRetentionPolicy",
            "logs:TagResource",
            "logs:UntagResource",
            "logs:ListTagsForResource",
        },
        {"arn:aws:logs:sa-east-1:<AWS_ACCOUNT_ID>:log-group:/aws/lambda/oncotimeline-*"},
    ),
    "DescribeCloudFrontPrefixList": (
        {"ec2:DescribeManagedPrefixLists", "ec2:GetManagedPrefixListEntries"},
        {"*"},  # Describe* has no resource-level permission
    ),
    "SingleHostPilot": (
        {
            "kms:*",
            "dlm:*",
            "ssm:*",
            "logs:*",
            "ec2:*",
            "iam:CreateInstanceProfile",
            "iam:DeleteInstanceProfile",
            "iam:GetInstanceProfile",
            "iam:AddRoleToInstanceProfile",
            "iam:RemoveRoleFromInstanceProfile",
            "iam:TagInstanceProfile",
            "iam:UntagInstanceProfile",
        },
        {"*"},  # mirrors live deploy-role statement for single-host pilot
    ),
}


def as_set(value):
    return {value} if isinstance(value, str) else set(value)


def main():
    doc = json.loads(
        (Path(__file__).parent / "github-deploy-policy-additions.json").read_text()
    )
    errors = []
    seen = {}
    for st in doc.get("Statement", []):
        sid = st.get("Sid")
        if sid in seen:
            errors.append(f"duplicate Sid {sid}")
        seen[sid] = st
        if st.get("Effect") != "Allow":
            errors.append(f"{sid}: Effect must be Allow")
        if "NotAction" in st or "NotResource" in st or "Principal" in st:
            errors.append(f"{sid}: NotAction/NotResource/Principal not allowed")
    if set(seen) != set(EXPECTED):
        errors.append(f"Sids {sorted(seen)} != {sorted(EXPECTED)}")
    for sid, (actions, resources) in EXPECTED.items():
        st = seen.get(sid)
        if not st:
            continue
        if as_set(st.get("Action", [])) != actions:
            errors.append(f"{sid}: actions {sorted(as_set(st.get('Action', [])))} != {sorted(actions)}")
        if as_set(st.get("Resource", [])) != resources:
            errors.append(f"{sid}: resources {sorted(as_set(st.get('Resource', [])))} != {sorted(resources)}")
    if errors:
        print("\n".join(errors))
        return 1
    print("Deploy-role policy additions OK (Sids, actions, resources pinned).")
    return 0


if __name__ == "__main__":
    sys.exit(main())
