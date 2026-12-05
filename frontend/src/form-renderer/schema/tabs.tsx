import { useRef, type KeyboardEvent } from 'react';

export interface TabItem {
  id: string;
  label: string;
  /** Marks a tab whose panel holds a refused field. */
  invalid?: boolean;
}

/** The id of a tab button and of its panel, for aria-controls / aria-labelledby. */
export function tabIds(prefix: string, id: string): { tab: string; panel: string } {
  return { tab: `${prefix}-tab-${id}`, panel: `${prefix}-panel-${id}` };
}

/**
 * A WAI-ARIA tab list (automatic activation): one tab stop, arrow keys move
 * between tabs (mirrored in a right-to-left page), Home and End jump to the
 * ends. The panels are the caller's, linked through {@link tabIds}.
 */
export function TabList({
  items,
  active,
  onSelect,
  label,
  prefix,
  className = 'form-tabs',
}: {
  items: TabItem[];
  active: string;
  onSelect: (id: string) => void;
  label: string;
  prefix: string;
  className?: string;
}) {
  const refs = useRef<Record<string, HTMLButtonElement | null>>({});
  const move = (to: number) => {
    const item = items[(to + items.length) % items.length];
    onSelect(item.id);
    refs.current[item.id]?.focus();
  };
  const onKeyDown = (e: KeyboardEvent<HTMLButtonElement>, index: number) => {
    const rtl = getComputedStyle(e.currentTarget).direction === 'rtl';
    const forward = rtl ? 'ArrowLeft' : 'ArrowRight';
    const back = rtl ? 'ArrowRight' : 'ArrowLeft';
    if (e.key === forward) move(index + 1);
    else if (e.key === back) move(index - 1);
    else if (e.key === 'Home') move(0);
    else if (e.key === 'End') move(items.length - 1);
    else return;
    e.preventDefault();
  };
  return (
    <div className={className} role="tablist" aria-label={label}>
      {items.map((item, i) => {
        const ids = tabIds(prefix, item.id);
        const selected = item.id === active;
        return (
          <button
            key={item.id}
            ref={(el) => {
              refs.current[item.id] = el;
            }}
            type="button"
            role="tab"
            id={ids.tab}
            aria-selected={selected}
            aria-controls={ids.panel}
            tabIndex={selected ? 0 : -1}
            className={`form-tab${selected ? ' is-active' : ''}${item.invalid ? ' is-invalid' : ''}`}
            onClick={() => onSelect(item.id)}
            onKeyDown={(e) => onKeyDown(e, i)}
          >
            {item.label}
          </button>
        );
      })}
    </div>
  );
}
