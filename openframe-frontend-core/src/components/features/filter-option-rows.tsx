'use client';

import type { FC } from 'react';
import { cn } from '../../utils/cn';
import { CheckboxCheckmarkIcon } from '../icons-v2-generated/signs-and-symbols/checkbox-checkmark-icon';
import { Button } from '../ui/button';
import { type PickChange, toggledPicks } from './filter-section-picks';
import type { FilterOption, FilterSection } from './filters-dropdown';

// Custom checkbox component
const FilterCheckbox: FC<{
  checked: boolean;
  disabled?: boolean;
  className?: string;
}> = ({ checked, disabled = false, className }) => {
  return (
    <div
      role="checkbox"
      aria-checked={checked}
      className={cn(
        'relative h-6 w-6 shrink-0 rounded-[6px] transition-all duration-150',
        checked ? 'bg-ods-accent' : 'bg-ods-bg-surface',
        !checked && 'border-2 border-ods-border',
        disabled && 'opacity-50',
        className,
      )}
    >
      {checked && (
        <div className="absolute inset-0 flex items-center justify-center text-ods-text-on-accent">
          <CheckboxCheckmarkIcon size={10} />
        </div>
      )}
    </div>
  );
};

export interface FilterOptionRowsProps {
  section: FilterSection;
  /** The options on screen: all of them, or what the section's search finds and the ticked ones. */
  shown: FilterOption[];
  /** The section's picks so far. */
  picks: string[];
  onPick: PickChange;
}

/** A section's options container: a row per option, ticked when picked, with its count. */
export function FilterOptionRows({ section, shown, picks, onPick }: FilterOptionRowsProps) {
  return (
    <div className="divide-y divide-ods-border overflow-hidden rounded-md border border-ods-border bg-ods-bg">
      {shown.map((option, index) => {
        // Handle separator type
        if (option.type === 'separator') {
          return <div key={`${section.id}-separator-${index}`} className="my-1 border-t border-ods-border" />;
        }

        const isSelected = picks.includes(option.id);

        return (
          <Button
            variant="row"
            type="button"
            key={`${section.id}-${option.id}-${index}`}
            data-filter-panel="option"
            onClick={() => onPick(current => toggledPicks(current, option.id, section.type))}
            data-state={isSelected ? 'active' : undefined}
            // A checked option sits on the raised surface; the hover still shows over it.
            data-tone="surface"
          >
            <FilterCheckbox checked={isSelected} />
            <span className="min-w-0 flex-1 truncate text-ods-text-primary text-h4" title={option.label}>
              {option.label}
            </span>
            {option.count !== undefined && (
              <span className="shrink-0 text-ods-text-secondary text-h6">{option.count.toLocaleString()}</span>
            )}
          </Button>
        );
      })}
    </div>
  );
}
