#!/usr/bin/env python3
from pathlib import Path
import json
import re
import sys
import xml.etree.ElementTree as ET

root = Path(__file__).resolve().parents[1]
errors: list[str] = []
source_roots = [root / "src", root / "tests", root / "integration"]
project_files = sorted(p for base in source_roots for p in base.rglob("*.csproj"))
cs_files = sorted(p for base in source_roots for p in base.rglob("*.cs"))

for project in project_files:
    try:
        ET.parse(project)
    except Exception as exc:
        errors.append(f"{project.relative_to(root)}: invalid XML: {exc}")


def stripped(text: str) -> tuple[str, str]:
    out: list[str] = []
    index = 0
    state = "code"
    quote = ""
    while index < len(text):
        char = text[index]
        next_char = text[index + 1] if index + 1 < len(text) else ""
        if state == "code":
            if char == "/" and next_char == "/":
                state = "line"
                index += 2
                continue
            if char == "/" and next_char == "*":
                state = "block"
                index += 2
                continue
            if char in ('"', "'"):
                if char == '"' and text[index:index + 3] == '"""':
                    state = "raw"
                    index += 3
                    continue
                state = "string"
                quote = char
                index += 1
                continue
            out.append(char)
            index += 1
        elif state == "line":
            if char == "\n":
                state = "code"
                out.append("\n")
            index += 1
        elif state == "block":
            if char == "*" and next_char == "/":
                state = "code"
                index += 2
            else:
                index += 1
        elif state == "raw":
            if text[index:index + 3] == '"""':
                state = "code"
                index += 3
            else:
                index += 1
        else:
            if char == "\\":
                index += 2
            elif char == quote:
                state = "code"
                index += 1
            else:
                index += 1
    return "".join(out), state


for source in cs_files:
    text = source.read_text(encoding="utf-8-sig")
    code, state = stripped(text)
    if state not in ("code", "line"):
        errors.append(f"{source.relative_to(root)}: unterminated {state}")
    for opening, closing in [("(", ")"), ("[", "]"), ("{", "}")]:
        if code.count(opening) != code.count(closing):
            errors.append(
                f"{source.relative_to(root)}: unbalanced {opening}{closing}: "
                f"{code.count(opening)} vs {code.count(closing)}"
            )

models = (root / "src/CUERipper.AI/Models.cs").read_text(encoding="utf-8-sig")
for prop in ["AiBaseUrl", "AiModel", "NfsServer", "NfsExportPath", "NfsMountPoint"]:
    if not re.search(rf"{prop} \{{ get; set; \}} = string\.Empty;", models):
        errors.append(f"{prop} must default to blank/configurable")

settings = (root / "src/CUERipper.AI/SettingsForm.cs").read_text(encoding="utf-8-sig")
for required in ["AI provider", "Base URL", "API key", "NFS server", "Export path", "Windows mount point"]:
    if required not in settings:
        errors.append(f"settings UI missing {required}")

program = (root / "src/CUERipper.AI/Program.cs").read_text(encoding="utf-8-sig")
for required in ["--capture", "--settings", "--export"]:
    if required not in program:
        errors.append(f"sidecar missing {required}")

required_paths = [
    "BUILDING.md",
    "CUERipper-AI.sln",
    "UPSTREAM.lock.json",
    "integration/CUERipper.AI.LegacyBridge.csproj",
    "scripts/Prepare-Upstream.ps1",
    "scripts/Build-Upstream.ps1",
    "scripts/Collect-Release.ps1",
]
for relative in required_paths:
    if not (root / relative).is_file():
        errors.append(f"required file missing: {relative}")

try:
    lock = json.loads((root / "UPSTREAM.lock.json").read_text(encoding="utf-8"))
    commit = lock.get("commit", "")
    if not re.fullmatch(r"[0-9a-f]{40}", commit):
        errors.append("UPSTREAM.lock.json commit must be a full lowercase SHA")

    workflow_dir = root / ".github/workflows"
    workflow_files = sorted(
        path
        for pattern in ("*.yml", "*.yaml")
        for path in workflow_dir.glob(pattern)
        if path.is_file()
    )
    if not workflow_files:
        errors.append("required workflow missing: .github/workflows/*.yml or *.yaml")
    else:
        required_workflow_content = [
            "submodules: recursive",
            "dotnet test",
            "Build-Upstream.ps1",
            "actions/upload-artifact@v4",
        ]
        valid_workflow = None
        validation_details: list[str] = []
        for workflow_path in workflow_files:
            workflow = workflow_path.read_text(encoding="utf-8-sig")
            missing = [item for item in required_workflow_content if item not in workflow]
            if commit and commit not in workflow:
                missing.append("checkout ref matching UPSTREAM.lock.json")
            if not missing:
                valid_workflow = workflow_path
                break
            validation_details.append(
                f"{workflow_path.relative_to(root)} missing: {', '.join(missing)}"
            )

        if valid_workflow is None:
            errors.append(
                "no GitHub Actions workflow contains the required build steps and upstream lock"
            )
            errors.extend(validation_details)
except Exception as exc:
    errors.append(f"could not validate upstream lock/workflow: {exc}")

solution = (root / "CUERipper-AI.sln").read_text(encoding="utf-8-sig")
for project in project_files:
    relative = str(project.relative_to(root)).replace("/", "\\")
    if relative not in solution:
        errors.append(f"solution does not include project: {relative}")

excluded_parts = {"upstream", "artifacts", "bin", "obj", ".git", ".vs"}
text_extensions = {".cs", ".csproj", ".md", ".ps1", ".json", ".yml", ".yaml"}
text_files = [
    p for p in root.rglob("*")
    if p.is_file()
    and p.suffix.lower() in text_extensions
    and not excluded_parts.intersection(p.relative_to(root).parts)
]
all_text = "\n".join(p.read_text(encoding="utf-8-sig", errors="ignore") for p in text_files)
if re.search(r"\b(sk-[A-Za-z0-9]{12,}|AIza[A-Za-z0-9_-]{20,})\b", all_text):
    errors.append("possible hard-coded API key")

if errors:
    print("STATIC CHECKS FAILED")
    print("\n".join("- " + error for error in errors))
    sys.exit(1)

print("STATIC CHECKS PASSED")
print(f"C# files checked: {len(cs_files)}")
print(f"Project files checked: {len(project_files)}")
print(f"Pinned upstream: {commit}")
