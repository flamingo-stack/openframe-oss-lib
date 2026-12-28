'use client';

import type { ReactNode } from 'react';

import { Card } from '../../ui/card';
import { useLoadingScope } from '../../ui/loading-scope';
import { P, Span, type TypographyProps } from '../../ui/typography';

/** The lines a fact's text usually takes in its card. */
const FACT_LINES = 2;

/**
 * One fact of a story or a CVE: its label, then its text (who it affects, what is at risk, the version it is fixed in).
 * While it is read the label stays and the text is bars.
 */
export function SecurityStoryFactCard({
  label,
  children,
  size = 'h4',
  lines = FACT_LINES,
  loading: loadingProp,
  optional,
}: {
  label: string;
  children?: ReactNode;
  /** Only some records have this fact. */
  optional?: boolean;
} & Pick<TypographyProps, 'size' | 'lines' | 'loading'>) {
  const loading = useLoadingScope() || !!loadingProp;
  return (
    <Card
      variant="fact"
      className="flex flex-col gap-[var(--spacing-system-xsf)] p-[var(--spacing-system-mf)]"
      data-loading-optional={optional || undefined}
    >
      <Span size="h5" tone="secondary">
        {label}
      </Span>
      {/* A link can be one long word (a commit's hash): it wraps anywhere rather than leave the card. */}
      <P size={size} loading={loading} lines={lines} className="[overflow-wrap:anywhere]">
        {children}
      </P>
    </Card>
  );
}
