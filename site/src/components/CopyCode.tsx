"use client";

import { useState } from "react";
import { Check, Copy } from "lucide-react";

interface CopyCodeProps {
  code: string;
}

export function CopyCode({ code }: CopyCodeProps) {
  const [copied, setCopied] = useState(false);
  const [failed, setFailed] = useState(false);

  const handleCopy = async () => {
    try {
      setFailed(false);
      await navigator.clipboard.writeText(code);
      setCopied(true);
      setTimeout(() => setCopied(false), 1800);
    } catch {
      setCopied(false);
      setFailed(true);
    }
  };

  return (
    <div className="relative min-w-0 max-w-full rounded-md border font-mono text-sm bg-[var(--bg)] border-[var(--border)] text-[var(--ink)]">
      <button
        type="button"
        onClick={handleCopy}
        aria-label="Copy code"
        className="absolute top-2.5 right-2.5 inline-flex items-center gap-1.5 rounded px-2.5 py-1 text-sm font-sans font-medium border border-[var(--border-strong)] bg-[var(--surface-elevated)] text-[var(--ink)] hover:border-[var(--accent)] transition-colors duration-150"
      >
        {copied ? <Check className="h-3.5 w-3.5" /> : <Copy className="h-3.5 w-3.5" />}
        <span>{copied ? "Copied" : "Copy"}</span>
      </button>
      <pre className="min-w-0 max-w-full p-4 pt-14 overflow-x-auto leading-relaxed">
        <code>{code}</code>
      </pre>
      <span role="status" className={failed ? "block px-4 pb-3" : "sr-only"}>
        {failed ? "Clipboard unavailable. Select and copy the code above." : copied ? "Code copied." : ""}
      </span>
    </div>
  );
}
