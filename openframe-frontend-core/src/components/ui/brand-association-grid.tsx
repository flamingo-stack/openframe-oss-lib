'use client';

import { cn } from '../../utils/cn';
import { BrandAssociationCard, type BrandAssociationItem } from './brand-association-card';

export interface BrandAssociationGridProps {
  items: BrandAssociationItem[];
  columns?: 2 | 3;
  className?: string;
  cardClassName?: string;
}

/**
 * Where the cards stand side by side, and their hairlines there. Three need the desktop's width: on a tablet a third
 * is narrower than a card's button. Spelled out, never assembled: Tailwind only emits a class it can read in the source.
 */
const COLUMN_LAYOUT = {
  2: {
    grid: 'content-md:grid-cols-2',
    between: 'content-md:border-r',
    row: 'content-md:border-b',
    lastRow: 'content-md:border-b-0',
  },
  3: {
    grid: 'content-lg:grid-cols-3',
    between: 'content-lg:border-r',
    row: 'content-lg:border-b',
    lastRow: 'content-lg:border-b-0',
  },
} as const;

export function BrandAssociationGrid({
  items,
  columns = 2,
  className = '',
  cardClassName = 'bg-ods-card border border-ods-border rounded-lg p-0 overflow-hidden',
}: BrandAssociationGridProps) {
  const layout = COLUMN_LAYOUT[columns];
  const itemsPerRow = columns;
  const rows = Math.ceil(items.length / itemsPerRow);

  /** The hairlines between the cards: under every card but the last in one column, between columns and rows side by side. */
  const getBorderClasses = (isLastRow: boolean, isLastInRow: boolean, globalIndex: number) =>
    cn(
      'border-ods-border',
      globalIndex < items.length - 1 && 'border-b',
      !isLastInRow && layout.between,
      isLastRow ? layout.lastRow : layout.row,
    );

  return (
    <div className={`${cardClassName} ${className}`}>
      {Array.from({ length: rows }, (_, rowIndex) => {
        const startIndex = rowIndex * itemsPerRow;
        const rowItems = items.slice(startIndex, startIndex + itemsPerRow);
        const isLastRow = rowIndex === rows - 1;

        return (
          <div key={rowIndex} className={cn('grid grid-cols-1', layout.grid)}>
            {rowItems.map((item, itemIndex) => {
              const globalIndex = startIndex + itemIndex;
              const isLastInRow = itemIndex === rowItems.length - 1;
              const borderClasses = getBorderClasses(isLastRow, isLastInRow, globalIndex);

              return <BrandAssociationCard key={globalIndex} item={item} className={borderClasses} />;
            })}
          </div>
        );
      })}
    </div>
  );
}
