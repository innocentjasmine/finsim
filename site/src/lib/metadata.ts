import type { Metadata } from "next";
import { SITE_URL } from "@/lib/site-config";

export const OG_IMAGE = {
  url: "/og-image.png",
  width: 1200,
  height: 630,
  alt: "FinSim network flow showing Bank A, FinSim Orchestrator, and Bank B handling TIMEOUT, UNKNOWN state, and ADR 0001 resolution (Pre-alpha, provenance: SYNTHETIC)",
} as const;

export interface PageMetadataOptions {
  title: string;
  description: string;
  path: string;
  type?: "website" | "article";
  isHome?: boolean;
}

export function normalizeCanonicalPath(path: string): string {
  const trimmed = path.trim();
  if (!trimmed || trimmed === "/") {
    return "/";
  }
  const withLeading = trimmed.startsWith("/") ? trimmed : `/${trimmed}`;
  return withLeading.endsWith("/") ? withLeading : `${withLeading}/`;
}

export function createPageMetadata({
  title,
  description,
  path,
  type = "website",
  isHome = false,
}: PageMetadataOptions): Metadata {
  const canonicalPath = normalizeCanonicalPath(path);
  const fullUrl = canonicalPath === "/" ? `${SITE_URL}/` : `${SITE_URL}${canonicalPath}`;
  const fullTitle = isHome ? title : `${title} | FinSim`;

  return {
    title: isHome ? { absolute: title } : title,
    description,
    alternates: {
      canonical: canonicalPath,
    },
    openGraph: {
      type,
      url: fullUrl,
      siteName: "FinSim",
      title: fullTitle,
      description,
      images: [OG_IMAGE],
    },
    twitter: {
      card: "summary_large_image",
      title: fullTitle,
      description,
      images: [OG_IMAGE.url],
    },
  };
}
