"""Compare the API catalogue, tutorial fixtures, docs consistency and exported site with their sources."""

import json
import re
from html.parser import HTMLParser
from pathlib import Path
from urllib.parse import parse_qs, unquote, urljoin, urlsplit

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "site/out"
EXAMPLES = "site/src/lib/payment-example.json"

_HEADING_RE = re.compile(r"^#{1,6}\s+(.+?)\s*#*\s*$")
_HTML_ANCHOR_RE = re.compile(r"<a\s+[^>]*(?:id|name)=[\"\']([^\"\']+)[\"\']", re.IGNORECASE)
_REF_DEF_RE = re.compile(r"^\s{0,3}\[([^\]]+)\]:\s*<?([^>\s]+)>?(?:\s.*)?$")
_INLINE_CODE_RE = re.compile(r"(`+)(.*?)\1")


def read(path, root=ROOT):
    return (root / path).read_text(encoding="utf-8")


def check_catalogue(spec, catalogue):
    operations = {
        (method.upper(), path): set(map(str, op["responses"]))
        for path, item in spec["paths"].items()
        for method, op in item.items()
        if isinstance(op, dict) and "responses" in op
    }
    remaining = dict(operations)
    rows = re.findall(
        r"`([A-Z]+) (/[^`?]+)(?:\?[^`]+)?` \| `\[(Implemented|Contract only)\]` \| ([^|]+)",
        catalogue,
    )
    for method, path, status, codes in rows:
        key = (method, path)
        if key not in remaining:
            raise ValueError(f"Unexpected or duplicate {status.lower()} operation {key}")
        expected = remaining.pop(key)
        actual = set(re.findall(r"`(\d{3})`", codes))
        if actual != expected:
            raise ValueError(f"{key} documents {actual}, OpenAPI declares {expected}")
    proposed_rows = re.findall(
        r"`([A-Z]+) (/[^`?]+)(?:\?[^`]+)?` \| `\[Proposed\]` \|",
        catalogue,
    )
    for method, path in proposed_rows:
        key = (method, path)
        if key in operations:
            raise ValueError(
                f"Operation {key} is marked [Proposed] but already exists in OpenAPI"
            )
    if remaining:
        raise ValueError(f"Missing catalogue operations {list(remaining)}")
    print(f"Checked {len(rows)} implemented/contract-only operations and their response codes")


def example_errors(schema, name, payload):
    from jsonschema import Draft202012Validator

    return [f"{EXAMPLES}: {name}{error.json_path[1:]}: {error.message}"
            for error in Draft202012Validator(schema).iter_errors(payload)]


def check_examples(spec, catalogue):
    samples = json.loads(read(EXAMPLES))
    for field, name in (("fault", "FaultRule"), ("debit", "PaymentLegRequest"),
                        ("credit", "PaymentLegRequest")):
        # Forbid typos in our examples without changing the public schema.
        schema = dict(spec["components"]["schemas"][name], additionalProperties=False)
        schema["components"] = spec["components"]
        if errors := example_errors(schema, field, samples[field]):
            raise ValueError("\n".join(errors))
    debit, credit, fault = (samples[k] for k in ("debit", "credit", "fault"))
    import yaml

    scenario = yaml.safe_load(read("docs/scenarios/lost-credit-timeout-and-recovery.yaml"))
    transfer = scenario["steps"][0]
    if scenario["network"] != "sandbox" or [s["expectedState"] for s in scenario["steps"]] != [
        "UNKNOWN", "COMPLETED"
    ]:
        raise ValueError("The tutorial requires sandbox recovery from UNKNOWN to COMPLETED")
    for leg, side, bank, direction in (
        (debit, "from", "bank-a", "DEBIT"), (credit, "to", fault["target"], "CREDIT")
    ):
        if leg["direction"] != direction or f"{bank}:{leg['accountReference']}" != transfer[side]:
            raise ValueError(f"Wrong participant or direction for {side}")
        if leg["money"] != {"amount": transfer["amount"], "currency": transfer["currency"]}:
            raise ValueError(f"{side} amount or currency differs from scenario")
    if any(debit[k] != credit[k] for k in ("transactionId", "reference")):
        raise ValueError("The two legs must describe the same payment")
    rule = dict(scenario["faultRules"][0])
    del rule["id"]
    snippet = catalogue.split("### 2.4 Fault Injection", 1)[1].split("```json")[1].split("```")[0]
    if fault != rule or json.loads(snippet) != rule:
        raise ValueError("Fault example differs from the offline scenario")
    home = read("site/src/components/HomeInteractive.tsx")
    keys = re.findall(r"Idempotency-Key: ([A-Za-z0-9_-]+)", home)
    expected = [debit["transactionId"] + "-debit", credit["transactionId"] + "-credit"]
    if keys != expected or len(set(keys)) != 2:
        raise ValueError(f"Homepage idempotency keys must be distinct and stable: {keys}")
    for leg in (debit, credit):
        if leg.get("provenance") != "SYNTHETIC":
            raise ValueError("Homepage payment legs must expose SYNTHETIC provenance")
        broken = {k: v for k, v in leg.items() if k != "transactionId"}
        if not example_errors(schema, "leg", broken):
            raise ValueError("PaymentLegRequest validation must reject a missing transactionId")
    print("Validated debit, credit and fault examples against OpenAPI and the scenario")


class Page(HTMLParser):
    def __init__(self, path):
        super().__init__()
        self.ids = set()
        self.links = []
        self.text = []
        self.feed(read(path))

    def handle_starttag(self, tag, attrs):
        attrs = dict(attrs)
        if "id" in attrs:
            self.ids.add(attrs["id"])
        if tag == "a" and attrs.get("href"):
            self.links.append(attrs["href"])

    def handle_data(self, data):
        self.text.append(data)


def check_fault_guide(spec):
    # Validate against the contract schema and the rendered page, not exact prose,
    # so rewording the guide does not break this check.
    properties = spec["components"]["schemas"]["FaultRule"]["properties"]
    stages = set(properties["stage"]["enum"])
    expected_stages = {
        "DEBIT", "DEBIT_SOURCE", "CREDIT", "CREDIT_DESTINATION", "RESOLVE_CREDIT",
        "REVERSAL", "RESOLVE_REVERSAL", "ATM_DISPENSE", "QUERY_DISPENSE",
        "COMPENSATE_UNFULFILLED",
    }
    if stages != expected_stages:
        raise ValueError(f"FaultRule stage enum {sorted(stages)} != {sorted(expected_stages)}")
    behaviors = set(properties["behavior"]["enum"])
    if behaviors != {"BEFORE_PROCESSING", "RESPONSE_LOST_AFTER_PROCESSING"}:
        raise ValueError(f"FaultRule behavior enum changed: {sorted(behaviors)}")
    if "delayMs" not in properties:
        raise ValueError("FaultRule schema no longer declares delayMs")
    exported = OUT / "docs/fault-injection/index.html"
    if not exported.exists():
        raise ValueError("Build the site before checking the rendered fault guide")
    text = " ".join(" ".join(Page(exported).text).split())
    required = stages | behaviors | {
        "delayMs", "FAULT_INJECTED", "UNKNOWN", "COMPLETED", "1 credit",
    }
    missing = sorted(token for token in required if token not in text)
    if missing:
        raise ValueError(f"Rendered fault guide is missing {missing}")
    trace = text.index("FAULT_INJECTED")
    if not trace < text.index("UNKNOWN", trace) < text.index("COMPLETED", trace):
        raise ValueError("Rendered fault guide resolution trace is out of order")
    sections = [text.index(token) for token in ("HTTP via Bash", "expect 201", "Cockpit / Demo")]
    if sections != sorted(sections):
        raise ValueError("Cockpit / Demo must follow the HTTP/CLI cleanup guidance")
    print("Checked fault guide against the FaultRule schema and rendered output")


def check_export():
    pages = {"/" + str(f.relative_to(OUT))[:-len("index.html")]: Page(f)
             for f in OUT.rglob("index.html")}
    if "/quickstart/" not in pages:
        raise ValueError("Build the site before running the documentation check")
    for source, page in pages.items():
        for href in page.links:
            url = urlsplit(urljoin(source, href))
            if url.netloc or url.scheme or url.path.startswith("/cockpit/"):
                continue
            if (OUT / url.path.lstrip("/")).is_file():
                continue
            target = url.path.rstrip("/") + "/"
            if target not in pages or (url.fragment and url.fragment not in pages[target].ids):
                raise ValueError(f"Broken link on {source} to {href}")
    for source in ("/quickstart/", "/"):
        links = [urlsplit(href) for href in pages[source].links]
        demos = [parse_qs(url.query) for url in links
                 if url.path == "/cockpit/" or "mode=" in url.query]
        if not demos and source == "/" and any(url.path.rstrip("/") == "/quickstart" for url in links):
            continue  # A local build may route the homepage to Quickstart.
        if not demos or any(q.get("mode") != ["demo"] or q.get("network") != ["sandbox"]
                            or q.get("tab") != ["workbench"] or "tx" in q or "transactionId" in q
                            for q in demos):
            raise ValueError(f"Invalid Demo link on {source}")
    print(f"Checked internal links and Demo navigation across {len(pages)} exported pages")


def _github_slug(heading_text):
    # Strip inline markdown links and formatting while preserving link text.
    text = re.sub(r"\[([^\]]+)\]\([^)]+\)", r"\1", heading_text)
    text = _INLINE_CODE_RE.sub(r"\2", text)
    text = re.sub(r"<[^>]+>", "", text)
    text = text.strip().lower()
    # Keep unicode word characters, spaces, and hyphens; drop punctuation.
    cleaned = []
    for ch in text:
        if ch.isalnum() or ch in (" ", "-", "_"):
            cleaned.append(ch)
    slug = "".join(cleaned).replace(" ", "-")
    return slug


def _extract_anchors(markdown_text):
    anchors = set()
    counts = {}
    in_fence = None
    for line in markdown_text.splitlines():
        stripped = line.lstrip()
        fence = re.match(r"^(```+|~~~+)", stripped)
        if fence:
            marker = fence.group(1)[0]
            if in_fence is None:
                in_fence = marker
            elif in_fence == marker:
                in_fence = None
            continue
        if in_fence is not None:
            continue
        line_no_code = _INLINE_CODE_RE.sub("", line)
        for match in _HTML_ANCHOR_RE.finditer(line_no_code):
            anchors.add(match.group(1))
        heading = _HEADING_RE.match(line)
        if heading:
            base = _github_slug(heading.group(1))
            if not base:
                continue
            count = counts.get(base, 0)
            counts[base] = count + 1
            anchors.add(base if count == 0 else f"{base}-{count}")
    return anchors


def _iter_markdown_links(markdown_text):
    """Yield (lineno, target) for inline and reference-style links outside code."""
    ref_defs = {}
    active_lines = []
    in_fence = None
    for lineno, line in enumerate(markdown_text.splitlines(), 1):
        stripped = line.lstrip()
        fence = re.match(r"^(```+|~~~+)", stripped)
        if fence:
            marker = fence.group(1)[0]
            if in_fence is None:
                in_fence = marker
            elif in_fence == marker:
                in_fence = None
            continue
        if in_fence is not None:
            continue
        ref_def = _REF_DEF_RE.match(line)
        if ref_def:
            ref_defs[ref_def.group(1).strip().lower()] = ref_def.group(2)
            continue
        cleaned = _INLINE_CODE_RE.sub("", line)
        active_lines.append((lineno, cleaned))

    for lineno, line in active_lines:
        i = 0
        n = len(line)
        while i < n:
            if line[i] != "[":
                i += 1
                continue
            close_bracket = line.find("]", i + 1)
            if close_bracket == -1:
                break
            label = line[i + 1:close_bracket]
            nxt = close_bracket + 1
            if nxt < n and line[nxt] == "(":
                # Balanced-parentheses scan so filenames with (...) work.
                depth = 1
                j = nxt + 1
                while j < n and depth > 0:
                    if line[j] == "(":
                        depth += 1
                    elif line[j] == ")":
                        depth -= 1
                    j += 1
                if depth == 0:
                    raw_target = line[nxt + 1:j - 1].strip()
                    if raw_target.startswith("<") and ">" in raw_target:
                        raw_target = raw_target[1:raw_target.index(">")]
                    else:
                        raw_target = raw_target.split(None, 1)[0] if raw_target else ""
                    if raw_target:
                        yield lineno, raw_target
                    i = j
                    continue
            elif nxt < n and line[nxt] == "[":
                close_ref = line.find("]", nxt + 1)
                if close_ref != -1:
                    ref_key = (line[nxt + 1:close_ref] or label).strip().lower()
                    if ref_key in ref_defs:
                        yield lineno, ref_defs[ref_key]
                    i = close_ref + 1
                    continue
            elif label.strip().lower() in ref_defs:
                yield lineno, ref_defs[label.strip().lower()]
            i = close_bracket + 1


def check_flyway_and_migration_docs(root=ROOT):
    migrations = sorted(root.glob("*/src/main/resources/db/migration/V*.sql"))
    if not migrations:
        raise ValueError("No Flyway migrations found")
    versions = {}
    for mig in migrations:
        match = re.match(r"V(\d+)__", mig.name)
        if not match:
            raise ValueError(f"Invalid Flyway migration filename: {mig.relative_to(root)}")
        ver = int(match.group(1))
        if ver in versions:
            raise ValueError(f"Duplicate Flyway version V{ver}: {versions[ver]} and {mig.name}")
        versions[ver] = mig.name
    expected_versions = set(range(1, max(versions) + 1))
    if set(versions) != expected_versions:
        raise ValueError(f"Gap in Flyway migration sequence: missing {sorted(expected_versions - set(versions))}")

    latest = max(versions)
    latest_name = versions[latest]
    latest_tag = f"V{latest}"
    next_tag = f"V{latest + 1}+"

    db_doc = read("docs/database.md", root)
    missing_in_db = [name for _, name in sorted(versions.items()) if name not in db_doc]
    if missing_in_db:
        raise ValueError(f"docs/database.md is missing Flyway migrations: {missing_in_db}")
    expected_testcontainers = f"`V1` through `{latest_tag}`"
    if expected_testcontainers not in db_doc:
        raise ValueError(f"docs/database.md Testcontainers note must reference {expected_testcontainers}")

    quickstart = read("docs/quickstart.md", root)
    expected_qs_range = f"`V1`–`{latest_tag}`"
    if expected_qs_range not in quickstart or latest_name not in quickstart:
        raise ValueError(f"docs/quickstart.md must reference {expected_qs_range} and `{latest_name}`")

    catalogue = read("docs/api-catalogue.md", root)
    expected_cat = f"Sequential after `{latest_name}` (`{next_tag}`)"
    if expected_cat not in catalogue:
        raise ValueError(f"docs/api-catalogue.md must reference {expected_cat}")
    print(f"Verified Flyway V1–{latest_tag} sequence and migration references")


def check_markdown_links(root=ROOT):
    md_files = [root / name for name in ("README.md", "GOVERNANCE.md", "MAINTAINERS.md")]
    docs_dir = root / "docs"
    if docs_dir.exists():
        md_files += sorted(docs_dir.rglob("*.md"))
    md_files = [p for p in md_files if p.exists()]

    anchor_cache = {}
    broken = []
    checked = 0

    for md in md_files:
        text = md.read_text(encoding="utf-8")
        anchor_cache[md.resolve()] = _extract_anchors(text)

    for md in md_files:
        text = md.read_text(encoding="utf-8")
        for lineno, target in _iter_markdown_links(text):
            if target.startswith(("http://", "https://", "mailto:", "file://")):
                continue
            parts = urlsplit(target)
            if parts.scheme or parts.netloc:
                continue
            checked += 1
            rel_path = unquote(parts.path)
            fragment = unquote(parts.fragment)
            if rel_path:
                resolved = (md.parent / rel_path).resolve()
                if not resolved.exists():
                    broken.append(f"{md.relative_to(root)}:{lineno} -> {target} (missing file)")
                    continue
            else:
                resolved = md.resolve()
            if fragment and resolved.suffix.lower() == ".md":
                if resolved not in anchor_cache:
                    anchor_cache[resolved] = _extract_anchors(resolved.read_text(encoding="utf-8"))
                if fragment not in anchor_cache[resolved]:
                    broken.append(f"{md.relative_to(root)}:{lineno} -> {target} (missing anchor #{fragment})")
    if broken:
        raise ValueError(f"Broken relative Markdown links or anchors: {broken}")
    print(f"Checked {checked} relative Markdown links and anchors across {len(md_files)} files")


def check_docs_and_adr_indexes(root=ROOT):
    warnings = []
    adr_dir = root / "docs/adr"
    adr_files = sorted(p for p in adr_dir.glob("*.md") if p.name != "README.md")
    seen_nums = {}
    for p in adr_files:
        match = re.match(r"^(\d{4})-[a-z0-9-]+\.md$", p.name)
        if not match:
            raise ValueError(f"Invalid ADR filename: {p.relative_to(root)}")
        num = int(match.group(1))
        if num in seen_nums:
            raise ValueError(f"Duplicate ADR number {num:04d}: {seen_nums[num]} and {p.name}")
        seen_nums[num] = p.name
    if seen_nums:
        expected_nums = set(range(min(seen_nums), max(seen_nums) + 1))
        gaps = sorted(expected_nums - set(seen_nums))
        if gaps:
            msg = f"WARNING: ADR numbering gap(s): {[f'{g:04d}' for g in gaps]}"
            warnings.append(msg)
            print(msg)

    index_path = root / "docs/README.md"
    if not index_path.exists():
        raise ValueError("Missing centralized documentation index docs/README.md")
    index_text = index_path.read_text(encoding="utf-8")
    docs_root = (root / "docs").resolve()
    index_resolved = index_path.resolve()
    linked = set()
    for _, target in _iter_markdown_links(index_text):
        if target.startswith(("http://", "https://", "mailto:")):
            continue
        rel = unquote(urlsplit(target).path)
        if not rel:
            continue
        resolved = (index_path.parent / rel).resolve()
        try:
            linked.add(resolved.relative_to(docs_root).as_posix())
        except ValueError:
            continue

    all_docs = {
        p.resolve().relative_to(docs_root).as_posix()
        for p in docs_root.rglob("*.md")
        if p.resolve() != index_resolved
    }
    unindexed = sorted(all_docs - linked)
    if unindexed:
        raise ValueError(f"Unindexed docs missing from docs/README.md: {unindexed}")
    print(f"Verified {len(adr_files)} ADR files and {len(all_docs)} indexed docs in docs/README.md")
    return warnings


if __name__ == "__main__":
    import yaml

    contract = yaml.safe_load(read("contract/finsim-v1.openapi.yaml"))
    catalogue = read("docs/api-catalogue.md")
    check_catalogue(contract, catalogue)
    check_examples(contract, catalogue)
    check_fault_guide(contract)
    check_export()
    check_flyway_and_migration_docs()
    check_markdown_links()
    check_docs_and_adr_indexes()
