import type { Metadata } from "next";
import Link from "next/link";

export const metadata: Metadata = {
  title: "Page Not Found",
  description: "The requested FinSim documentation or marketing route does not exist.",
  robots: {
    index: false,
    follow: false,
  },
};

export default function NotFound() {
  return (
    <main className="pt-[68px] flex-1 flex items-center">
      <section className="w-full py-24">
        <div className="w-full max-w-[1200px] mx-auto px-6">
          <p className="font-mono text-sm font-semibold text-[var(--accent)]">404 NOT_FOUND</p>
          <h1 className="mt-3 text-[clamp(2rem,3.5vw,3rem)] font-bold tracking-[-0.03em] leading-[1.08]">
            Route not found in FinSim.
          </h1>
          <p className="mt-4 text-base text-[var(--muted)] max-w-[54ch]">
            This URL does not match any page in the FinSim documentation hub or public site.
          </p>
          <div className="mt-8 flex flex-wrap gap-3">
            <Link
              href="/"
              className="inline-flex items-center px-4 py-2 rounded-md bg-[var(--accent)] text-[var(--accent-ink)] text-sm font-semibold hover:bg-[var(--accent-hover)] transition-colors duration-150"
            >
              Back to Home
            </Link>
            <Link
              href="/docs/"
              className="inline-flex items-center px-4 py-2 rounded-md border border-[var(--border-strong)] bg-[var(--surface-elevated)] text-sm font-semibold hover:border-[var(--accent)] transition-colors duration-150"
            >
              Browse Docs
            </Link>
          </div>
        </div>
      </section>
    </main>
  );
}
