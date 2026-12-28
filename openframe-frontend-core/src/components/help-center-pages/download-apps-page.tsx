'use client';

/**
 * `<DownloadAppsPage>`: every way to install OpenFrame, on one page.
 *
 *   - The desktop app: every system at once, one card each (a download page
 *     lists its platforms; it does not hide them behind tabs, so nothing moves
 *     when a visitor looks for another system). In a card the installer is THE
 *     action (the other architecture is a quieter button) and each package
 *     manager is one row under it, with its copy button.
 *   - The mobile app: the store badges, and the install QR code beside them. The
 *     code and the address it encodes are the server's (`mobile.install`): the
 *     website's install link, which the server answers with a redirect to the
 *     phone's store. This page redirects nobody, and with no install link from
 *     the server it draws no code.
 *   - `web`: the way in for someone who installs nothing (the website's trial
 *     signup). The host names the words and the button; the page draws the card,
 *     in the frame of every other card on it.
 *
 * DATA: all of it is the server's answer (`DownloadsPublic`), read by
 * `useDownloads` against `endpoint` (default `DOWNLOADS_API_PATH`; embedders
 * pass their `/content` proxy path), the one request every download button on
 * the page shares. `initialData` (hub SSR) is the answer, with no fetch. The
 * lib holds no link of its own and no fallback: the page ADAPTS, so a system
 * with no installer and no command has no card, a store with no listing has no
 * badge, and a section with nothing to offer is not drawn.
 *
 * A HOST DECIDES `showDesktop`: the website shows the desktop app only to a
 * visitor whose main action is the download; the desktop shell hides it (it is
 * the app already running).
 *
 * The chrome is the canonical `PageShell` + frozen `PageLayout`.
 */

import type { ComponentType, ReactNode } from 'react';
import { useHelpCenterTitleSize } from '../../contexts/help-center-title-size-context';
import { useRouter } from '../../embed-shims/next-navigation';
import { useCopyToClipboard } from '../../hooks/use-copy-to-clipboard';
import { useDownloads } from '../../hooks/use-downloads';
import { TILE_SIZE } from '../../styles/component-sizes';
import {
  DESKTOP_OS_LABELS,
  DOWNLOAD_ARCHITECTURE_LABELS,
  DOWNLOADS_API_PATH,
  DOWNLOADS_MOBILE_TAGLINE,
  DOWNLOADS_MOBILE_TITLE,
  DOWNLOADS_TAGLINE,
  DOWNLOADS_TITLE,
  OPEN_APP_LABEL,
  type AppDownload,
  type DownloadActionEvent,
  type DownloadsPublic,
  type MobileAppLinks,
} from '../../types/downloads';
import { cn } from '../../utils/cn';
import { formatUrlForDisplay } from '../../utils/format';
import { DESKTOP_OSES, type DesktopOs } from '../../utils/visitor-os';
import { SharedPageFaq } from '../faq/faq-section';
import { CommandBox } from '../features/command-box';
import { AppleLogoIcon } from '../icons-v2-generated/brand-logos/apple-logo-icon';
import { WindowsLogoGreyIcon } from '../icons-v2-generated/brand-logos/windows-logo-grey-icon';
import { Download01Icon } from '../icons-v2-generated/interface/download-01-icon';
import { ExternalLinkIcon } from '../icons-v2-generated/interface/external-link-icon';
import { PageShell } from '../layout/article-detail-layout';
import { PageLayout } from '../layout/page-layout';
import { LoadingRegion } from '../loading/loading-region';
import { TextLineSkeleton, UnifiedSkeleton } from '../loading/unified-skeleton';
import { Button } from '../ui/button/button';
import { LoadError } from '../ui/error-state';
import { TextHold } from '../ui/layout-hold';
import { useLoadingScope } from '../ui/loading-scope';
import { MobileAppQr } from '../ui/mobile-app-qr';
import { AppStoreBadge, GooglePlayBadge, StoreBadgeLinks } from '../ui/store-badges';

export interface DownloadAppsPageProps {
  /** GET endpoint for the public projection. Default `DOWNLOADS_API_PATH`. */
  endpoint?: string;
  /** Optional SSR hydrate (hub server-read): skips the initial client fetch. */
  initialData?: DownloadsPublic;
  /** Render the standalone `<PageShell>`. Default true. Pass false when the host
   *  layout already provides the page container (e.g. openframe-frontend). */
  shell?: boolean;
  /** Back-button config. Default: none. */
  backButton?: { label?: string; href?: string } | false;
  /** Page title. Default by what is offered (`DOWNLOADS_TITLE` / `DOWNLOADS_MOBILE_TITLE`). */
  title?: string;
  /** Page subtitle. Default by what is offered. */
  subtitle?: string;
  /** Offer the desktop app. Default true. False: the mobile app only. */
  showDesktop?: boolean;
  /** Open the store listings in a new tab. Default true. */
  openStoresInNewTab?: boolean;
  /** Called when a visitor downloads an installer or copies an install command (the host's analytics). */
  onDownloadAction?: (event: DownloadActionEvent) => void;
  /**
   * Once an installer is downloaded, the link that opens the app it installs, which then stands in
   * for that row's download button ("Open the app"); nothing keeps the download. The host decides
   * both, as it is the one that knows a download happened (the website tags each click with the
   * id the link carries). Absent: every installer stays a download.
   */
  openAppHref?: (download: AppDownload) => string | null | undefined;
  /** The closing card, under the mobile app: using OpenFrame without installing anything. Default: none. */
  web?: DownloadAppsWebOption;
}

/** The "no install" card: the host's words and its own button (the page holds no signup link). */
export interface DownloadAppsWebOption {
  title: string;
  description: string;
  /** The host's button (the website's trial signup). */
  action: ReactNode;
}

const SECTIONS_CLASS = 'flex flex-col gap-[var(--spacing-system-xlf)]';
const SECTION_CLASS = 'flex flex-col gap-[var(--spacing-system-lf)]';
const CARDS_GRID_CLASS = 'grid grid-cols-1 gap-[var(--spacing-system-lf)] content-lg:grid-cols-2';
/** One card takes the row; two or more share it. */
const cardsGridClass = (cards: number) => (cards > 1 ? CARDS_GRID_CLASS : 'grid grid-cols-1');
const CARD_CLASS =
  'flex flex-col gap-[var(--spacing-system-lf)] rounded-md border border-ods-border bg-ods-card p-[var(--spacing-system-lf)]';
const CARD_HEADER_CLASS = 'flex items-center gap-[var(--spacing-system-sf)]';
/** A card header's logo and name, a card's one line of copy and the scan card's text column: loaded and loading. */
const CARD_ICON_CLASS = 'h-6 w-6 shrink-0 text-ods-text-secondary';
const CARD_TITLE_CLASS = 'm-0 text-ods-text-primary text-h3';
const CARD_LINE_CLASS = 'm-0 text-ods-text-secondary text-h4';
const SCAN_TEXT_CLASS = 'flex flex-col gap-[var(--spacing-system-sf)]';
const BUTTONS_CLASS = 'flex flex-wrap gap-[var(--spacing-system-sf)]';
const COMMANDS_CLASS = 'flex flex-col gap-[var(--spacing-system-mf)]';
/** An install command's text, loaded and loading: it wraps between its words. */
const COMMAND_CLASS = 'break-words text-ods-accent';
const SCAN_CARD_CLASS = 'content-md:flex-row content-md:items-center content-md:justify-between';
const QR_CLASS = `${TILE_SIZE.qr} shrink-0`;
/** `StoreBadgeLinks`' row and badge size, which the loading store card draws with the same artwork. */
const STORE_BADGES_CLASS = 'flex flex-wrap items-center gap-[var(--spacing-system-lf)]';
const STORE_BADGE_CLASS = 'h-12 w-auto';
const MOBILE_STORE_CARD_LINE = 'Get alerts and respond to tickets on the go.';
const MOBILE_SCAN_TITLE = 'Scan with your phone';
/** The scan card's line, around the address the code opens. */
const mobileScanLine = (address: string): string => `Point your camera at the code, or open ${address} on your phone.`;
/** Stands for the install address while it is read: as long as a typical one, never shown. */
const HELD_INSTALL_ADDRESS = 'example.com/mobile';

const OS_ICONS: Partial<Record<DesktopOs, ComponentType<{ className?: string }>>> = {
  mac: AppleLogoIcon,
  windows: WindowsLogoGreyIcon,
};

/** A card's heading row: a small logo, the name, and one quiet line of detail at the far end. */
function CardHeader({
  icon: Icon,
  title,
  detail,
}: {
  icon?: ComponentType<{ className?: string }>;
  title: string;
  detail?: string;
}) {
  return (
    <div className={CARD_HEADER_CLASS}>
      {Icon && <Icon className={CARD_ICON_CLASS} />}
      <h3 className={CARD_TITLE_CLASS}>{title}</h3>
      {detail && <p className="m-0 ml-auto text-right text-ods-text-secondary text-h6">{detail}</p>}
    </div>
  );
}

interface SystemRows {
  os: DesktopOs;
  installers: AppDownload[];
  commands: AppDownload[];
}

/**
 * The rows per system, in the order they arrived. The page adapts to what the
 * deployment names: a system is offered when it has an installer OR a package
 * manager command, and a system with neither has no card at all.
 */
function rowsBySystem(downloads: readonly AppDownload[]): SystemRows[] {
  return DESKTOP_OSES.map(os => ({
    os,
    installers: downloads.filter(d => d.os === os && d.kind === 'binary' && d.url),
    commands: downloads.filter(d => d.os === os && d.kind === 'command' && d.command),
  })).filter(system => system.installers.length > 0 || system.commands.length > 0);
}

function installerLabel(
  { label, os, architecture }: Pick<AppDownload, 'label' | 'os' | 'architecture'>,
  siblings: number,
): string {
  if (label) return label;
  const name = `Download for ${DESKTOP_OS_LABELS[os]}`;
  const qualifier = architecture ? DOWNLOAD_ARCHITECTURE_LABELS[architecture] : null;
  // One installer for a system needs no qualifier; two are told apart by their architecture.
  return siblings > 1 && qualifier ? `${name} (${qualifier})` : name;
}

/** One system's card: its logo and name, its installers side by side, then each package manager as one row. */
function SystemCard({
  system,
  onDownloadAction,
  openAppHref,
}: {
  system: SystemRows;
  onDownloadAction?: DownloadAppsPageProps['onDownloadAction'];
  openAppHref?: DownloadAppsPageProps['openAppHref'];
}) {
  const { copy } = useCopyToClipboard({
    successTitle: 'Copied',
    successDescription: 'Paste it into your terminal and press Return.',
  });
  const requirements = [...new Set(system.installers.map(d => d.minOsLabel).filter((l): l is string => !!l))];
  const report = (action: DownloadActionEvent['action'], row: AppDownload) =>
    onDownloadAction?.({ action, id: row.id, os: row.os, architecture: row.architecture });
  return (
    <div className={CARD_CLASS}>
      <CardHeader
        icon={OS_ICONS[system.os]}
        title={DESKTOP_OS_LABELS[system.os]}
        detail={requirements.length > 0 ? `Requires ${requirements.join(' or ')}` : undefined}
      />
      {system.installers.length > 0 && (
        <div className={BUTTONS_CLASS}>
          {system.installers.map((download, index) => {
            const openApp = openAppHref?.(download);
            return openApp ? (
              <Button
                key={download.id}
                variant={index === 0 ? 'accent' : 'outline'}
                href={openApp}
                leftIcon={<ExternalLinkIcon className="h-5 w-5" />}
              >
                {OPEN_APP_LABEL}
              </Button>
            ) : (
              <Button
                key={download.id}
                variant={index === 0 ? 'accent' : 'outline'}
                href={download.url ?? undefined}
                download
                leftIcon={<Download01Icon className="h-5 w-5" />}
                onClick={() => report('installer', download)}
              >
                {installerLabel(download, system.installers.length)}
              </Button>
            );
          })}
        </div>
      )}
      {system.commands.length > 0 && (
        <div className={COMMANDS_CLASS}>
          {system.commands.map(row =>
            row.command ? (
              <CommandBox
                key={row.id}
                title={row.label ?? undefined}
                command={row.command}
                commandClassName={COMMAND_CLASS}
                copyAriaLabel={`Copy the ${row.label ?? 'install'} command`}
                onCopy={() => {
                  void copy(row.command as string);
                  report('command', row);
                }}
              />
            ) : null,
          )}
        </div>
      )}
    </div>
  );
}

/** The closing card: one line of what the web offers, and the host's button at the far end. */
function WebCard({ web }: { web: DownloadAppsWebOption }) {
  return (
    <section
      aria-labelledby="download-web"
      className={cn(CARD_CLASS, 'content-md:flex-row content-md:items-center content-md:justify-between')}
    >
      <div className="flex flex-col gap-[var(--spacing-system-xsf)]">
        <h2 id="download-web" className={CARD_TITLE_CLASS}>
          {web.title}
        </h2>
        <p className={CARD_LINE_CLASS}>{web.description}</p>
      </div>
      <div className="shrink-0">{web.action}</div>
    </section>
  );
}

/**
 * What a deployment typically offers per system: its installers (by architecture), and one command per package manager
 * (Homebrew; WinGet and Chocolatey). A command's text only holds the lines the read one takes, so it names a made-up
 * app, in words as long as a typical one's. There is no Linux build to download yet, so its card is drawn only when the
 * answer has one.
 */
const SKELETON_SYSTEMS: { os: DesktopOs; installers: (string | null)[]; commands: string[] }[] = [
  { os: 'mac', installers: [null], commands: ['brew install --cask example-app-shell'] },
  {
    os: 'windows',
    installers: ['x64', 'arm64'],
    commands: ['winget install --id ExampleCo.ExampleAppConsole', 'choco install example-app-shell -y'],
  },
];

/** A loading command box's copy button: the button is drawn, there is nothing to copy yet. */
const NO_COMMAND_TO_COPY = () => {};

/**
 * The desktop cards while the server's answer loads: one card per system in `SKELETON_SYSTEMS` (in the loaded grid's
 * own rule), each with its real logo and name, the requirement line as a bar, its installer buttons (a bar as wide as
 * the default label, so they wrap as the read ones do) and its install commands' boxes, each under its package
 * manager's name as a bar.
 */
function SystemCardsSkeleton() {
  return (
    <div className={cardsGridClass(SKELETON_SYSTEMS.length)}>
      {SKELETON_SYSTEMS.map(({ os, installers, commands }) => {
        const Icon = OS_ICONS[os];
        return (
          <div key={os} className={CARD_CLASS}>
            <div className={CARD_HEADER_CLASS}>
              {Icon && <Icon className={CARD_ICON_CLASS} />}
              <h3 className={CARD_TITLE_CLASS}>{DESKTOP_OS_LABELS[os]}</h3>
              <TextLineSkeleton type="h6" className="ml-auto w-32" />
            </div>
            <div className={BUTTONS_CLASS} inert aria-hidden>
              {installers.map(architecture => (
                <Button key={architecture ?? os} variant="outline" leftIcon={<Download01Icon className="h-5 w-5" />}>
                  <TextHold>{installerLabel({ label: null, os, architecture }, installers.length)}</TextHold>
                </Button>
              ))}
            </div>
            <div className={COMMANDS_CLASS}>
              {commands.map(command => (
                <CommandBox
                  key={command}
                  loading={{ active: true, command, title: true }}
                  command=""
                  commandClassName={COMMAND_CLASS}
                  onCopy={NO_COMMAND_TO_COPY}
                />
              ))}
            </div>
          </div>
        );
      })}
    </div>
  );
}

/**
 * The mobile cards while the server's answer loads: the store card (its line and both store badges, static artwork,
 * real; the device name as a bar) and the scan card (its heading real, the address line and the code as skeletons).
 */
function MobileCardsSkeleton() {
  return (
    <div className={cardsGridClass(2)}>
      <div className={CARD_CLASS}>
        <div className={CARD_HEADER_CLASS}>
          <TextLineSkeleton type="h3" className="w-48" />
        </div>
        <p className={CARD_LINE_CLASS}>{MOBILE_STORE_CARD_LINE}</p>
        <div className={STORE_BADGES_CLASS} inert aria-hidden>
          <AppStoreBadge className={STORE_BADGE_CLASS} />
          <GooglePlayBadge className={STORE_BADGE_CLASS} />
        </div>
      </div>
      <div className={cn(CARD_CLASS, SCAN_CARD_CLASS)}>
        <div className={SCAN_TEXT_CLASS}>
          <CardHeader title={MOBILE_SCAN_TITLE} />
          <p className={CARD_LINE_CLASS}>
            <TextHold>{mobileScanLine(HELD_INSTALL_ADDRESS)}</TextHold>
          </p>
        </div>
        <UnifiedSkeleton className={QR_CLASS} />
      </div>
    </div>
  );
}

function Section({ id, title, children }: { id: string; title: string; children: ReactNode }) {
  return (
    <section aria-labelledby={id} className={SECTION_CLASS}>
      <h2 id={id} className="m-0 text-ods-text-primary text-h2">
        {title}
      </h2>
      {children}
    </section>
  );
}

/** Which devices the store card names: only the stores the server has a listing for. */
function storeCardTitle(links: MobileAppLinks): string {
  if (links.appStoreUrl && links.googlePlayUrl) return 'iPhone, iPad and Android';
  return links.appStoreUrl ? 'iPhone and iPad' : 'Android';
}

export function DownloadAppsPage({
  endpoint = DOWNLOADS_API_PATH,
  initialData,
  shell = true,
  backButton = false,
  title,
  subtitle,
  showDesktop = true,
  openStoresInNewTab = true,
  onDownloadAction,
  openAppHref,
  web,
}: DownloadAppsPageProps) {
  const { data, isLoading, error, reload } = useDownloads({ endpoint, initialData });
  // In a page's loading state the answer is read: the page draws its sections' skeletons, never nothing.
  const scoped = useLoadingScope();
  // The page adapts to the server's answer: a section exists only for what it names.
  const systems = showDesktop && data ? rowsBySystem(data.desktop) : [];
  const mobile = data?.mobile ?? null;
  const hasMobile = !!mobile && (!!mobile.appStoreUrl || !!mobile.googlePlayUrl);
  // Until the answer lands, a host that offers the desktop app is titled for it.
  const offersDesktop = showDesktop && (!data || systems.length > 0);

  let body: ReactNode;
  if (error && !data && !scoped) {
    body = <LoadError message="Could not load the downloads" onRetry={reload} />;
  } else if (!data || scoped) {
    body =
      isLoading || scoped ? (
        // ONE region announces the page's loading; the sections inside it are silent.
        <LoadingRegion label="Loading the downloads" className={SECTIONS_CLASS}>
          {showDesktop && (
            <Section id="download-desktop" title="Desktop app">
              <SystemCardsSkeleton />
            </Section>
          )}
          <Section id="download-mobile" title="Mobile app">
            <MobileCardsSkeleton />
          </Section>
        </LoadingRegion>
      ) : null;
  } else {
    body = (
      <>
        {systems.length > 0 && (
          <Section id="download-desktop" title="Desktop app">
            <div className={cardsGridClass(systems.length)}>
              {systems.map(system => (
                <SystemCard
                  key={system.os}
                  system={system}
                  onDownloadAction={onDownloadAction}
                  openAppHref={openAppHref}
                />
              ))}
            </div>
          </Section>
        )}

        {mobile && hasMobile && (
          <Section id="download-mobile" title="Mobile app">
            <div className={cardsGridClass(mobile.install ? 2 : 1)}>
              <div className={CARD_CLASS}>
                <CardHeader title={storeCardTitle(mobile)} />
                <p className={CARD_LINE_CLASS}>{MOBILE_STORE_CARD_LINE}</p>
                <StoreBadgeLinks
                  appStoreUrl={mobile.appStoreUrl}
                  googlePlayUrl={mobile.googlePlayUrl}
                  openInNewTab={openStoresInNewTab}
                />
              </div>
              {mobile.install && (
                <div className={cn(CARD_CLASS, SCAN_CARD_CLASS)}>
                  <div className={SCAN_TEXT_CLASS}>
                    <CardHeader title={MOBILE_SCAN_TITLE} />
                    <p className={CARD_LINE_CLASS}>{mobileScanLine(formatUrlForDisplay(mobile.install.url))}</p>
                  </div>
                  <MobileAppQr install={mobile.install} className={QR_CLASS} />
                </div>
              )}
            </div>
          </Section>
        )}
      </>
    );
  }

  return (
    <DownloadAppsChrome
      shell={shell}
      backButton={backButton}
      title={title ?? (offersDesktop ? DOWNLOADS_TITLE : DOWNLOADS_MOBILE_TITLE)}
      subtitle={subtitle ?? (offersDesktop ? DOWNLOADS_TAGLINE : DOWNLOADS_MOBILE_TAGLINE)}
    >
      <div className={SECTIONS_CLASS}>
        {body}
        {web && <WebCard web={web} />}
      </div>
      <SharedPageFaq />
    </DownloadAppsChrome>
  );
}

/** The page's chrome: the standalone `PageShell` or the host's padded box, and the frozen `PageLayout` header. */
function DownloadAppsChrome({
  shell,
  title,
  subtitle,
  backButton,
  children,
}: Required<Pick<DownloadAppsPageProps, 'shell' | 'title' | 'subtitle' | 'backButton'>> & { children: ReactNode }) {
  const titleSize = useHelpCenterTitleSize();
  const router = useRouter();
  const backCfg =
    backButton === false
      ? undefined
      : { label: backButton.label ?? 'Back to home', onClick: () => router.push(backButton.href ?? '/') };
  const inner = (
    <PageLayout title={title} subtitle={subtitle} backButton={backCfg} titleSize={titleSize} titleWrap>
      {children}
    </PageLayout>
  );
  return shell ? <PageShell>{inner}</PageShell> : <div className="page-shell-content">{inner}</div>;
}
