"""Check reduced motion in the built Cockpit. Requires Playwright and web/dist."""

import argparse
import json
import os
from pathlib import Path
import subprocess
import time
from urllib.error import URLError
from urllib.request import urlopen

from playwright.sync_api import expect, sync_playwright

ROOT = Path(__file__).resolve().parents[1]
WEB_DIR = ROOT / "web"
DIST_INDEX = WEB_DIR / "dist" / "index.html"
ORIGIN = "http://127.0.0.1:8143"


def collect_diagnostics(page, preference, console_messages):
    dom = page.evaluate(
        """(preference) => {
            const nodes = Array.from(document.querySelectorAll('.react-flow__node')).map(node => {
                const rect = node.getBoundingClientRect();
                const style = getComputedStyle(node);
                return {
                    id: node.getAttribute('data-id'),
                    visibility: style.visibility,
                    width: rect.width,
                    height: rect.height,
                    handleCount: node.querySelectorAll('.react-flow__handle').length,
                };
            });
            const edges = Array.from(document.querySelectorAll('.react-flow__edge')).map(edge => {
                const path = edge.querySelector('.react-flow__edge-path');
                let pathLength = null;
                if (path && typeof path.getTotalLength === 'function') {
                    try { pathLength = path.getTotalLength(); } catch {}
                }
                return {
                    id: edge.getAttribute('data-id') || edge.getAttribute('data-testid'),
                    className: edge.getAttribute('class'),
                    animated: edge.classList.contains('animated'),
                    pathLength,
                };
            });
            const edgeAnimations = Array.from(document.querySelectorAll('.react-flow__edge-path'))
                .flatMap(path => path.getAnimations().map(animation => ({
                    name: animation.animationName ?? null,
                    playState: animation.playState,
                    iterations: animation.effect?.getTiming().iterations ?? null,
                })));
            const allAnimations = document.getAnimations().map(animation => ({
                name: animation.animationName ?? null,
                playState: animation.playState,
                iterations: animation.effect?.getTiming().iterations ?? null,
            }));
            return {
                preference,
                matchMediaReduced: window.matchMedia('(prefers-reduced-motion: reduce)').matches,
                nodeCount: nodes.length,
                nodes,
                edgeCount: edges.length,
                edges,
                animatedEdgeCount: edges.filter(e => e.animated).length,
                edgeInfiniteAnimationCount: edgeAnimations.filter(a => a.iterations === Infinity).length,
                edgeAnimations,
                infiniteAnimationCount: allAnimations.filter(a => a.iterations === Infinity).length,
                animations: allAnimations,
            };
        }""",
        preference,
    )
    for group in ("animations", "edgeAnimations"):
        for animation in dom[group]:
            if animation["iterations"] == float("inf"):
                animation["iterations"] = "infinite"
    dom["consoleMessages"] = list(console_messages)
    return dom


def wait_for_topology_ready(page):
    """Wait for all three nodes to be visible and both SVG edge paths to have nonzero length."""
    page.wait_for_function(
        """() => {
            const requiredIds = ['bank:bank-a', 'bank:bank-b', 'hub'];
            const nodesOk = requiredIds.every(id => {
                const node = document.querySelector(`.react-flow__node[data-id="${id}"]`);
                if (!node) return false;
                const rect = node.getBoundingClientRect();
                return getComputedStyle(node).visibility === 'visible' && rect.width > 0 && rect.height > 0;
            });
            const paths = Array.from(document.querySelectorAll('.react-flow__edge .react-flow__edge-path'));
            const edgesOk = paths.length >= 2 && paths.every(path => {
                try { return path.getTotalLength() > 0; } catch { return false; }
            });
            return nodesOk && edgesOk;
        }"""
    )


def wait_for_server(process, timeout_s=20.0):
    deadline = time.monotonic() + timeout_s
    while time.monotonic() < deadline:
        if process.poll() is not None:
            raise RuntimeError(f"Vite preview exited early with code {process.returncode}")
        try:
            with urlopen(ORIGIN, timeout=1):
                return
        except (URLError, TimeoutError):
            time.sleep(0.1)
    raise RuntimeError("Vite preview did not become ready before timeout")


def stop_server(process):
    if process.poll() is not None:
        return
    process.terminate()
    try:
        process.wait(timeout=10)
    except subprocess.TimeoutExpired:
        process.kill()
        process.wait(timeout=5)


def check_motion(browser, preference, iteration=1):
    expected_reduced = preference == "reduce"
    context = browser.new_context(reduced_motion=preference)
    context.tracing.start(screenshots=True, snapshots=True)
    page = context.new_page()
    console_messages = []
    page.on(
        "console",
        lambda msg: console_messages.append({"type": msg.type, "text": msg.text})
        if msg.type in ("error", "warning")
        else None,
    )
    page.on("pageerror", lambda err: console_messages.append({"type": "pageerror", "text": str(err)}))
    failed = False
    try:
        page.goto(ORIGIN + "/?mode=demo&tab=workbench&network=sandbox", wait_until="domcontentloaded")
        actual_reduced = page.evaluate(
            "() => window.matchMedia('(prefers-reduced-motion: reduce)').matches"
        )
        if actual_reduced != expected_reduced:
            raise AssertionError(
                f"Expected matchMedia prefers-reduced-motion: reduce == {expected_reduced}, "
                f"got {actual_reduced}"
            )

        # Verify the initial topology renders cleanly before triggering the transfer.
        wait_for_topology_ready(page)

        page.get_by_role("button", name="Timeout → UNKNOWN ($50)").click()
        page.get_by_role("button", name="Run Preset").click()
        expect(
            page.get_by_text("Outcome uncertain — retries blocked (409 RECONCILIATION_REQUIRED)")
        ).to_be_visible()
        expect(page.get_by_text("DEBIT OK", exact=True)).to_be_visible()
        expect(page.get_by_text("CREDIT TIMEOUT", exact=True)).to_be_visible()
        expect(page.get_by_text("UNKNOWN", exact=True).first).to_be_visible()
        expect(page.get_by_text("Lifecycle", exact=True)).to_be_visible()

        # Confirm the updated topology still has all three visible nodes and both SVG paths.
        wait_for_topology_ready(page)

        animated_edges = page.locator(".react-flow__edge.animated")
        if expected_reduced:
            expect(animated_edges).to_have_count(0)
            infinite = page.evaluate(
                """() => document.getAnimations().filter(
                    animation => animation.effect?.getTiming().iterations === Infinity
                ).length"""
            )
            if infinite:
                raise AssertionError(f"Found {infinite} infinite animations with reduced motion")
        else:
            expect(animated_edges).to_have_count(2)
            # Scope the animation check to payment-edge SVG paths so unrelated status
            # pulses cannot satisfy the topology motion check.
            page.wait_for_function(
                """() => {
                    const paths = Array.from(
                        document.querySelectorAll('.react-flow__edge.animated .react-flow__edge-path')
                    );
                    return paths.length >= 2 && paths.every(path =>
                        path.getAnimations().some(
                            animation => animation.effect?.getTiming().iterations === Infinity
                        )
                    );
                }"""
            )
    except Exception:
        failed = True
        prefix = ROOT / f"cockpit-motion-failure-{preference}-{iteration}"
        try:
            page.screenshot(path=f"{prefix}.png", full_page=True)
        except Exception as shot_err:
            print(f"Warning: could not capture screenshot {prefix.name}.png: {shot_err}")
        try:
            diag = collect_diagnostics(page, preference, console_messages)
            Path(f"{prefix}.json").write_text(json.dumps(diag, indent=2, allow_nan=False) + "\n", encoding="utf-8")
            print(f"Motion check diagnostics ({preference}, run {iteration}):")
            print(json.dumps(diag, indent=2, allow_nan=False))
        except Exception as diag_err:
            print(f"Warning: could not collect diagnostics: {diag_err}")
        raise
    finally:
        if failed:
            try:
                context.tracing.stop(
                    path=str(ROOT / f"cockpit-motion-failure-{preference}-{iteration}-trace.zip")
                )
            except Exception as trace_err:
                print(f"Warning: could not save Playwright trace: {trace_err}")
        else:
            context.tracing.stop()
        context.close()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--repeat",
        type=int,
        default=1,
        help="Number of consecutive runs per motion preference (default: 1).",
    )
    args = parser.parse_args()
    if args.repeat < 1:
        raise ValueError("--repeat must be >= 1")
    if not DIST_INDEX.exists():
        raise FileNotFoundError(
            f"Missing built bundle {DIST_INDEX}. Run `npm --prefix web run build` first."
        )

    process = subprocess.Popen(
        [
            "node",
            "node_modules/vite/bin/vite.js",
            "preview",
            "--host",
            "127.0.0.1",
            "--port",
            "8143",
            "--strictPort",
        ],
        cwd=WEB_DIR,
    )
    try:
        wait_for_server(process)
        with sync_playwright() as playwright:
            browser = playwright.chromium.launch(executable_path=os.getenv("CHROMIUM_PATH"))
            try:
                for i in range(1, args.repeat + 1):
                    check_motion(browser, "reduce", iteration=i)
                    check_motion(browser, "no-preference", iteration=i)
            finally:
                browser.close()
        print(f"Cockpit motion checks passed ({args.repeat} run(s) per motion mode)")
    finally:
        stop_server(process)


if __name__ == "__main__":
    main()
