import type { KeyboardEvent, ReactNode } from "react";

interface TabListProps<T extends string> {
  /** Names the tabs and, in `tabPanelProps`, their panel. */
  id: string;
  label: string;
  tabs: readonly { key: T; label: ReactNode }[];
  selected: T;
  onSelect: (key: T) => void;
  vertical?: boolean;
  className: string;
  tabClassName: (selected: boolean) => string;
}

/** Tabs that share one panel. The list is one tab stop; the arrow keys, Home and End move the selection with the focus. */
export function TabList<T extends string>({
  id,
  label,
  tabs,
  selected,
  onSelect,
  vertical = false,
  className,
  tabClassName,
}: TabListProps<T>) {
  const handleKeyDown = (event: KeyboardEvent<HTMLButtonElement>, index: number) => {
    // Alt+Left is the browser's Back.
    if (event.altKey || event.ctrlKey || event.metaKey || event.shiftKey) return;
    const targets: Record<string, number> = {
      [vertical ? "ArrowUp" : "ArrowLeft"]: (index - 1 + tabs.length) % tabs.length,
      [vertical ? "ArrowDown" : "ArrowRight"]: (index + 1) % tabs.length,
      Home: 0,
      End: tabs.length - 1,
    };
    const next = tabs[targets[event.key]];
    if (!next) return;
    event.preventDefault();
    onSelect(next.key);
    document.getElementById(`${id}-tab-${next.key}`)?.focus();
  };

  return (
    <div
      role="tablist"
      aria-label={label}
      aria-orientation={vertical ? "vertical" : "horizontal"}
      className={className}
    >
      {tabs.map((tab, index) => (
        <button
          key={tab.key}
          id={`${id}-tab-${tab.key}`}
          type="button"
          role="tab"
          aria-selected={tab.key === selected}
          aria-controls={`${id}-panel`}
          tabIndex={tab.key === selected ? 0 : -1}
          onClick={() => onSelect(tab.key)}
          onKeyDown={(event) => handleKeyDown(event, index)}
          className={tabClassName(tab.key === selected)}
        >
          {tab.label}
        </button>
      ))}
    </div>
  );
}

export function tabPanelProps(id: string, selected: string) {
  return {
    id: `${id}-panel`,
    role: "tabpanel",
    "aria-labelledby": `${id}-tab-${selected}`,
    tabIndex: 0,
  };
}
