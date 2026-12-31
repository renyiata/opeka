#!/usr/bin/env python3
"""Checks comments and documents against "Writing style" in docs/development.md, as far as a script can judge.

Run it from anywhere in the repository. Known cases are in check-text-known.txt, and only new ones fail.
`--accept` rewrites that list. It should only ever get shorter.
"""

import io
import re
import subprocess
import sys
import tokenize
from collections import Counter, defaultdict
from ipaddress import ip_address, ip_network
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
KNOWN = Path(__file__).with_name("check-text-known.txt")
SELF = {".github/scripts/check-text.py", ".github/scripts/check-text-known.txt"}
DEFINED_IN = ("docs/requirements.md", "docs/rules.md", "docs/evidence.md")

C_LIKE = {".kt", ".kts", ".ts", ".js"}
HASH = {".sh", ".yaml", ".yml", ".toml", ".properties"}
DOCUMENTS = {".md", ".html"}
# Recorded data and generated files.
SKIPPED = re.compile(r"^(scenarios/|LICENSE|app/gradlew|app/mobile/schemas/|world/package-lock|server/uv\.lock|app/core/src/.*resources/)")
TESTS = re.compile(r"(^|/)(tests?|androidTest|testFixtures)/")

ID = r"(?:[A-Z]{2,}(?:-[A-Z]{2,})*-\d+|P\d{1,2})"
RULE_ID = re.compile(rf"(?<![\w-]){ID}(?![\w-])")
EVIDENCE = re.compile(r"(?<![\w-])E-[A-Z][A-Z0-9-]*[A-Z0-9]\b")
ONLY_ID = re.compile(rf"^[\s(\[]*{ID}(?:\s*(?:,|/|and|to|or)?\s*{ID})*[\s)\].:]*$")
# Names of standards that look like rule IDs.
STANDARDS = re.compile(r"^(SHA|AES|UTF|ISO|MPL|BSD|CC|GPL|AGPL|LGPL|LICENSE|TLS|RFC|HTTP|API|EN|USB|PBKDF|CP|OFL|IEEE)-\d+$")
FIRST_PERSON = re.compile(r"(?<![\w'./-])(?:I|I'm|I'd|I've|I'll|[Mm]e|[Mm]y|[Mm]yself|[Mm]ine)(?![\w'/-])")
QUOTED = re.compile(r'"[^"\n]*"|“[^”\n]*”|`[^`\n]*`')
ADDRESS = re.compile(r"(?<![\w.])(\d{1,3}(?:\.\d{1,3}){3})(?![\w.])")
PRIVATE = [ip_network(n) for n in ("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16")]
HOME = re.compile(r"\b(?!opeka\.home)[\w-]+\.home\.arpa\b")
LINK = re.compile(r"\[[^\]]*\]\(([^)\s]+)\)")
FILE = re.compile(r"(?<![\w./-])((?:docs|library|server|app|world|scenarios|\.github)/[\w./-]*\w|(?:README|CHANGELOG)\.md)")
SECTION = re.compile(r"`?([\w./-]+\.md)`?,?\s+(?:section|part)s?\s+(\d+)|\b(?:section|part)s?\s+(\d+)\s+of\s+(?:the\s+)?`?([\w./-]+\.md)`?", re.I)
HEADING = re.compile(r"^#{2,}\s+(\d+)\.", re.M)


def c_comments(text: str) -> list[tuple[int, str]]:
    """Comments of Kotlin and TypeScript. Skips strings, so that an address in one is no comment."""
    found, i, line = [], 0, 1
    while i < len(text):
        two = text[i : i + 2]
        if two == "//":
            end = text.find("\n", i)
            end = len(text) if end < 0 else end
            found.append((line, text[i + 2 : end]))
        elif two == "/*":
            end = text.find("*/", i + 2)
            end = len(text) if end < 0 else end + 2
            found.append((line, text[i:end]))
        elif text.startswith('"""', i):
            end = text.find('"""', i + 3)
            end = len(text) if end < 0 else end + 3
        elif text[i] in "\"'`":
            end = i + 1
            while end < len(text) and text[end] != text[i] and (text[end] != "\n" or text[i] == "`"):
                end += 2 if text[end] == "\\" else 1
            end += 1
        else:
            end = i + 1
        line += text.count("\n", i, end)
        i = end
    return found


def python_comments(text: str) -> list[tuple[int, str]]:
    found, before = [], tokenize.NEWLINE
    for token in tokenize.generate_tokens(io.StringIO(text).readline):
        if token.type == tokenize.COMMENT:
            found.append((token.start[0], token.string.lstrip("#")))
        # A string that starts a line is a docstring.
        elif token.type == tokenize.STRING and before in (tokenize.NEWLINE, tokenize.INDENT, tokenize.DEDENT, tokenize.NL):
            found.append((token.start[0], token.string.strip("\"'")))
        if token.type != tokenize.COMMENT:
            before = token.type
    return found


def comments(file: str, text: str) -> list[tuple[int, str]]:
    suffix = Path(file).suffix
    if suffix in C_LIKE:
        return c_comments(text)
    if suffix == ".py":
        return python_comments(text)
    if suffix in HASH:
        return [(n, m[1]) for n, one in enumerate(text.splitlines(), 1) if (m := re.search(r"(?:^|\s)#(?!!)(.*)$", one))]
    if suffix == ".xml":
        return [(text.count("\n", 0, m.start()) + 1, m[1]) for m in re.finditer(r"<!--(.*?)-->", text, re.S)]
    if suffix in DOCUMENTS:
        text = re.sub(r"```.*?```", lambda m: re.sub(r"[^\n]", " ", m[0]), text, flags=re.S)
        text = re.sub(r"<(script|style)\b.*?</\1>", lambda m: re.sub(r"[^\n]", " ", m[0]), text, flags=re.S)
        return list(enumerate(text.splitlines(), 1))
    return []


problems: list[tuple[str, int, str]] = []
names = subprocess.check_output(["git", "ls-files", "-co", "--exclude-standard"], cwd=ROOT, text=True).splitlines()
files: dict[str, str] = {}
for name in names:
    if name in SELF or SKIPPED.match(name) or not (ROOT / name).is_file():
        continue
    try:
        files[name] = (ROOT / name).read_text(encoding="utf-8")
    except UnicodeDecodeError:
        continue

defined: dict[str, list[tuple[str, int]]] = defaultdict(list)
elsewhere: set[str] = set()
for name in DEFINED_IN:
    for number, line in enumerate(files.get(name, "").splitlines(), 1):
        if row := re.match(rf"\|\s*\**`?({ID}|E-[A-Z0-9-]+)`?\**\s*\|", line):
            defined[row[1]].append((name, number))
        # Later rules have a heading or the bold start of a list item instead of a row, or a column of a table.
        elif line.startswith("#") or re.match(r"[-*] \*\*|\| [\w ]+ \(P\d+\) \|", line):
            elsewhere |= set(re.findall(r"\bP\d{1,2}\b", line.split(":**")[0]))
for one in elsewhere - set(defined):
    defined[one].append(("docs/rules.md", 0))
rules = files.get("library/rules.yaml", "")
in_rules = set(re.findall(r"^\s*- id: (P\d+)", rules, re.M))

for one, places in defined.items():
    if len(places) > 1:
        problems += [(name, number, f"{one} is defined twice") for name, number in places[1:]]

for name, text in files.items():
    is_document = Path(name).suffix in DOCUMENTS
    for start, comment in comments(name, text):
        lines = comment.splitlines() or [""]
        bare = re.sub(r"^\s*(/?\*+/?)?|\*/\s*$", "", comment, flags=re.M).strip()
        if not is_document and not TESTS.search(name) and ONLY_ID.match(bare):
            problems.append((name, start, f"Only a rule ID: {bare}"))
        # A quote can go over a line break.
        unquoted = QUOTED.sub(lambda m: " " * len(m[0]), comment)
        for offset, line in enumerate(unquoted.splitlines()):
            if found := FIRST_PERSON.search(line):
                problems.append((name, start + offset, f'"{found[0]}": {" ".join(lines[offset].split())[:90]}'))
        for offset, line in enumerate(lines):
            for one in {*RULE_ID.findall(line), *EVIDENCE.findall(line)}:
                if one not in defined and one not in in_rules and not STANDARDS.match(one):
                    problems.append((name, start + offset, f"{one} is not defined"))
            for match in SECTION.finditer(line):
                target, number = (match[1], match[2]) if match[1] else (match[4], match[3])
                full = target if target in files else f"docs/{target}"
                if full in files and number not in HEADING.findall(files[full]):
                    problems.append((name, start + offset, f"{target} has no section {number}"))
            for target in {t.rstrip(".") for t in FILE.findall(line)}:
                base = Path(name).parts[0]
                if not (ROOT / target).exists() and not (ROOT / base / target).exists() and not re.search(r"/(build|dist|data|backups)\b|/v\d", target):
                    problems.append((name, start + offset, f"{target} doesn't exist"))
            if is_document:
                for target in LINK.findall(line):
                    path = target.split("#")[0]
                    if path and "://" not in path and not path.startswith("mailto:") and not (ROOT / name).parent.joinpath(path).exists():
                        problems.append((name, start + offset, f"The link {target} leads nowhere"))
    for number, line in enumerate(text.splitlines(), 1):
        for found in ADDRESS.findall(line):
            try:
                if any(ip_address(found) in network for network in PRIVATE):
                    problems.append((name, number, f"Private address {found}"))
            except ValueError:
                pass
        problems += [(name, number, f"Home network name {found}") for found in HOME.findall(line)]

# Without line numbers, so that moving a line is no new problem.
now = Counter(f"{name}: {what}" for name, _, what in problems)
if "--accept" in sys.argv:
    KNOWN.write_text("".join(f"{one}\n" for one in sorted(now.elements())))
known = Counter(KNOWN.read_text().splitlines()) if KNOWN.exists() else Counter()
fresh = now - known
gone = known - now
for name, number, what in problems:
    if fresh[f"{name}: {what}"] > 0:
        fresh[f"{name}: {what}"] -= 1
        print(f"::error file={name},line={number}::{name}:{number} {what}")
if gone:
    print(f"{gone.total()} known cases are fixed. Take them off the list with --accept.")
print(f"{(now - known).total()} new, {(now & known).total()} known.")
sys.exit(1 if now - known or gone else 0)
