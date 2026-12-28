'use client';

import { useMemo, useState } from 'react';
import { normalizeToolTypeWithFallback } from '../../../utils/tool-utils';
import {
  LogCopyIconButton,
  LogDrawer,
  logSourceLabels,
  LogsPageView,
  type LogsTableColumnId,
  type LogsTableColumnWidths,
  LogsTableView,
} from '../../features/logs';
import { AppLayoutDrawerContainerContext } from '../../navigation/app-layout-context';
import { ToolBadge } from '../../platform/ToolBadge';
import { Button } from '../../ui/button';
import { DeviceCard } from '../../ui/device-card';
import { useProductDemoCast } from '../cast';
import { buildLogsFixture, LOGS_FIXTURE_SEARCH } from '../fixtures/logs';
import type { ProductScreenViewProps } from '../types';

const noop = () => {};
const NO_FILTERS: Record<string, string[]> = {};
/** A row's action buttons carry nothing in a picture and squeeze what the row is about: both renderings drop them. */
const ACTION_COLUMNS: LogsTableColumnId[] = ['copy', 'quickView', 'open'];
/**
 * Beside the open drawer the table keeps when, how bad and what happened: the
 * tool and the device are in the drawer, and their widths would push the
 * message past the frame's edge. The three kept columns need 880px of grid,
 * which the screen's layout width (1360, `product-screen.tsx`) leaves beside
 * the drawer.
 */
const BESIDE_DRAWER_HIDDEN: LogsTableColumnId[] = [...ACTION_COLUMNS, 'tool', 'source'];
/**
 * On a phone's card (a 132-179px row at a 320-375px window) the product's 200px Log ID and 120px status columns both
 * shrink, and the status column lost the most: WARNING was cut to "WARN". Below a 640px window the status column is
 * its tag's own width (WARNING's is 70px) and Log ID takes the rest (46px beside it at 320), its date and id ending in
 * "…"; its 40px floor still shows the date's start ("10/6…"), and leaves WARNING whole down to a 126px row. Below
 * that floor the tag gives way, its label ending in "…". From 640px the cards are wide enough for the product's widths,
 * so a tablet's card is as it was. The step is the window's (`sm:`), not the frame's, as on the Scripts card: the frame
 * is a content area, and `content-sm:` would read a tablet's ~580px card and change it too.
 */
const PHONE_CARD_WIDTHS: LogsTableColumnWidths = {
  logId: 'min-w-[2.5rem] flex-1 sm:flex-initial sm:w-[200px]',
  status: 'min-w-0 sm:w-[120px]',
};
const logHref = () => '#';
const copyAction = () => <LogCopyIconButton />;

/**
 * The product's Logs page with one entry open in the Log Details drawer; the narrow rendering is the table alone.
 *
 * The wide table is the product's grid. The narrow rendering (a carousel card, a phone's or a tablet's width) keeps
 * the card rows: the grid's message column would start some 880px in, past the card's edge, and a picture cannot
 * scroll.
 */
export default function LogsScreen({ compact = false }: ProductScreenViewProps) {
  // The drawer portals into this box, so it stays inside the screen, docked beside the table.
  const [dock, setDock] = useState<HTMLDivElement | null>(null);
  const cast = useProductDemoCast('logs');
  const { entries, facets, selected, selectedDetails, selectedDevice } = useMemo(() => buildLogsFixture(cast), [cast]);

  return (
    <div className="flex h-full bg-ods-bg">
      {/* Clipped, not a scroll container: the page's sticky toolbar and table header measure from the frame, as they do from the product's page. */}
      <div className="min-w-0 flex-1 overflow-clip">
        {/* No title row: the job is named above the picture. The search shows the query the rows answer. */}
        <LogsPageView
          showHeader={false}
          className="p-[var(--spacing-system-l)]"
          search={LOGS_FIXTURE_SEARCH}
          onSearchChange={noop}
          onOpenFilters={noop}
        >
          <LogsTableView
            logs={entries}
            facets={facets}
            filters={NO_FILTERS}
            onFilterChange={noop}
            getLogHref={logHref}
            renderCopyAction={copyAction}
            onQuickView={noop}
            hiddenColumns={compact ? ACTION_COLUMNS : BESIDE_DRAWER_HIDDEN}
            columnWidths={compact ? PHONE_CARD_WIDTHS : undefined}
            layout={compact ? 'cards' : 'grid'}
          />
        </LogsPageView>
      </div>

      {!compact && (
        <div ref={setDock} className="relative w-[calc(400px+var(--spacing-system-m))] shrink-0">
          {dock && (
            <AppLayoutDrawerContainerContext.Provider value={dock}>
              <LogDrawer
                docked
                isOpen
                onClose={noop}
                description={<div className="whitespace-pre-wrap break-words">{selectedDetails}</div>}
                statusTag={selected.status}
                timestamp={selected.timestamp}
                infoFields={[
                  { label: 'Log ID', value: selected.logId },
                  {
                    label: 'Source',
                    value: <ToolBadge toolType={normalizeToolTypeWithFallback(selected.source.toolType)} />,
                  },
                  { label: 'Device', value: logSourceLabels(selected.device).deviceName },
                ]}
                deviceCard={
                  <DeviceCard
                    {...selectedDevice}
                    actions={{
                      moreButton: { visible: false },
                      detailsButton: {
                        visible: true,
                        component: (
                          <Button variant="outline" className="shrink-0">
                            Details
                          </Button>
                        ),
                      },
                    }}
                  />
                }
              />
            </AppLayoutDrawerContainerContext.Provider>
          )}
        </div>
      )}
    </div>
  );
}
