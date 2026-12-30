"use client";

import Link from "next/link";
import { usePathname } from "next/navigation";
import { useEffect, useRef, useState } from "react";
import { Menu, Moon, Sun, X } from "lucide-react";
import { BrandMark } from "@/components/BrandMark";
import { NAV_ITEMS, REPO_URL } from "@/lib/site-config";

export function SiteHeader() {
  const pathname = usePathname();
  const normalizedPath = pathname.replace(/\/+$/, "") || "/";
  const isHome = normalizedPath === "/";
  const [scrolled, setScrolled] = useState(false);
  const [isDark, setIsDark] = useState(false);
  const [mobileOpen, setMobileOpen] = useState(false);
  const row = useRef<HTMLDivElement>(null);
  const [compact, setCompact] = useState(false);

  useEffect(() => {
    const container = row.current;
    if (!container) return;
    const [brand, nav, actions] = container.children;
    const theme = actions.firstElementChild!;
    // Keep the desktop links measurable even when enlarged text needs the menu.
    const observer = new ResizeObserver(() => {
      const style = getComputedStyle(container);
      const available = container.clientWidth - parseFloat(style.paddingLeft) - parseFloat(style.paddingRight);
      const required = brand.scrollWidth + nav.scrollWidth + theme.getBoundingClientRect().width
        + 2 * parseFloat(style.columnGap);
      setCompact(required > available);
    });
    for (const element of [container, brand, nav, theme]) observer.observe(element);
    return () => observer.disconnect();
  }, []);

  useEffect(() => {
    setIsDark(document.documentElement.classList.contains("dark"));
  }, []);

  useEffect(() => {
    const onScroll = () => setScrolled(window.scrollY > 16);
    onScroll();
    window.addEventListener("scroll", onScroll, { passive: true });
    return () => window.removeEventListener("scroll", onScroll);
  }, []);

  const toggleTheme = () => {
    const next = !isDark;
    document.documentElement.classList.toggle("dark", next);
    try {
      window.localStorage.setItem("finsim-theme", next ? "dark" : "light");
    } catch {
      // ignore storage errors
    }
    setIsDark(next);
  };

  const transparentTop = isHome && !scrolled && !mobileOpen;

  return (
    <>
      <header
        className={`fixed top-0 left-0 right-0 z-40 h-[68px] flex items-center border-b text-[var(--ink)] transition-[background-color,border-color,color] duration-200 ${
          transparentTop
            ? "bg-transparent border-transparent"
            : "bg-[var(--nav-bg)] backdrop-blur-md border-[var(--border)]"
        }`}
      >
        <div ref={row} className="w-full max-w-[1200px] mx-auto px-[12px] sm:px-6 flex items-center justify-between gap-[8px] sm:gap-6">
          <Link
            href="/"
            className="inline-flex items-center gap-[8px] text-[1.2rem] font-bold tracking-[-0.03em] whitespace-nowrap"
          >
            <BrandMark className="h-[28px] w-[28px]" />
            <span>FinSim</span>
          </Link>

          <nav aria-label="Primary navigation" className={`hidden lg:flex items-center gap-7 ${compact ? "absolute invisible w-max" : ""}`}>
            {NAV_ITEMS.map((item) => {
              const active =
                normalizedPath === item.href ||
                normalizedPath.startsWith(item.href + "/");
              return (
                <Link
                  key={item.href}
                  href={item.href}
                  className={`text-sm font-medium whitespace-nowrap transition-colors duration-150 ${
                    active
                      ? "text-[var(--accent)] font-semibold"
                      : "text-[var(--muted)] hover:text-[var(--ink)]"
                  }`}
                >
                  {item.label}
                </Link>
              );
            })}
            <a
              href={REPO_URL}
              target="_blank"
              rel="noopener noreferrer"
              className="text-sm font-medium text-[var(--muted)] hover:text-[var(--ink)] transition-colors duration-150 whitespace-nowrap"
            >
              GitHub
            </a>
          </nav>

          <div className="flex shrink-0 items-center gap-[8px]">
            <button
              type="button"
              onClick={toggleTheme}
              aria-label="Toggle color theme"
              className="h-[36px] w-[36px] rounded-md border border-[var(--border-strong)] bg-[var(--surface-elevated)] text-[var(--ink)] inline-flex items-center justify-center hover:border-[var(--accent)] transition-colors duration-150"
            >
              {isDark ? <Sun className="h-[16px] w-[16px]" /> : <Moon className="h-[16px] w-[16px]" />}
            </button>

            <button
              type="button"
              onClick={() => setMobileOpen((v) => !v)}
              aria-label="Toggle navigation menu"
              aria-expanded={mobileOpen}
              className={`${compact ? "" : "lg:hidden"} h-[36px] w-[36px] rounded-md border border-[var(--border-strong)] bg-[var(--surface-elevated)] text-[var(--ink)] inline-flex items-center justify-center hover:border-[var(--accent)] transition-colors duration-150`}
            >
              {mobileOpen ? <X className="h-[16px] w-[16px]" /> : <Menu className="h-[16px] w-[16px]" />}
            </button>
          </div>
        </div>
      </header>

      {mobileOpen && (
        <div className={`fixed top-[68px] left-0 right-0 z-30 ${compact ? "" : "lg:hidden"} max-h-[calc(100dvh-68px)] overflow-y-auto overscroll-contain bg-[var(--surface-elevated)] border-b border-[var(--border)] px-6 py-4 text-[var(--ink)]`}>
          <nav aria-label="Mobile navigation" className="flex flex-col divide-y divide-[var(--border)]">
            {NAV_ITEMS.map((item) => (
              <Link
                key={item.href}
                href={item.href}
                onClick={() => setMobileOpen(false)}
                className="py-3 text-base font-medium"
              >
                {item.label}
              </Link>
            ))}
            <Link
              href="/contributing"
              onClick={() => setMobileOpen(false)}
              className="py-3 text-base font-medium"
            >
              Contributing
            </Link>
            <Link
              href="/about"
              onClick={() => setMobileOpen(false)}
              className="py-3 text-base font-medium"
            >
              About
            </Link>
            <a
              href={REPO_URL}
              target="_blank"
              rel="noopener noreferrer"
              onClick={() => setMobileOpen(false)}
              className="py-3 text-base font-medium"
            >
              GitHub
            </a>
          </nav>
        </div>
      )}
    </>
  );
}
