'use client';

import React from 'react';
import { cn } from '../../utils/cn';
import { HoverCard, HoverCardContent, HoverCardTrigger } from '../hover-card';
import {
  AnthropicLogoGreyIcon,
  Chevron02DownIcon,
  GeminiLogoGreyIcon,
  OpenaiLogoGreyIcon,
} from '../icons-v2-generated';
import { MediaSkeleton, TextLineSkeleton } from '../loading/unified-skeleton';
import { Popover, PopoverContent, PopoverTrigger } from '../popover';
import { ActionsMenuDropdown } from '../ui/actions-menu';
import { CircularProgress } from '../ui/circular-progress';
import { useLoadingScope } from '../ui/loading-scope';
import { Tooltip, TooltipContent, TooltipProvider, TooltipTrigger } from '../ui/tooltip';
import { useChatAppearance } from './chat-appearance-context';
import type { ModelDisplayProps, ModelUsageBreakdown } from './types';
import { CHAT_APPEARANCE } from './types/chat.types';
import { type ChatUsagePanelData, chatContextTone, contextRatio, formatTokensFull } from './usage/chat-usage';
import { CHAT_USAGE_TONE_COLOR, ChatUsagePanel } from './usage/chat-usage-panel';

const getProviderIcon = (provider?: string) => {
  if (!provider) return null;

  const providerLower = provider.toLowerCase();

  switch (providerLower) {
    case 'anthropic':
    case 'claude':
      return <AnthropicLogoGreyIcon className="h-4 w-4" />;
    case 'openai':
      return <OpenaiLogoGreyIcon size={16} color="currentColor" />;
    case 'google':
    case 'gemini':
    case 'google-gemini':
    case 'google_gemini':
      return <GeminiLogoGreyIcon size={16} />;
    default:
      return null;
  }
};

/** What the tail's budget is: the agent's per-chat budget, not the model's window. */
const CONTEXT_BUDGET_HINT =
  'Tokens this chat holds in memory. Older messages are summarized before the budget fills up.';

const formatTokenCount = (count: number): string => {
  if (count >= 1_000_000) {
    const val = count / 1_000_000;
    return Number.isInteger(val) ? `${val}M` : `${val.toFixed(1)}M`;
  }
  if (count >= 1_000) {
    const val = count / 1_000;
    return Number.isInteger(val) ? `${val}K` : `${val.toFixed(1)}K`;
  }
  return String(count);
};

// Type predicate rather than a plain `boolean`: the early `if
// (!hasAnyBreakdownRow(breakdown)) return inline;` below then narrows
// `breakdown` to non-undefined for the whole hover-card branch, so the
// per-row reads need no non-null assertions.
const hasAnyBreakdownRow = (breakdown?: ModelUsageBreakdown): breakdown is ModelUsageBreakdown =>
  !!breakdown && !!(breakdown.haikuRewriter || breakdown.haikuClassifier || breakdown.haikuSummarizer);

/**
 * The counter as the Usage panel's trigger: a button (Tab, Enter or Space opens it) with a ring in the chat context's
 * colour. The panel opens above the counter; focus stays in the composer, and Esc or a click outside closes it.
 */
function UsagePanelTrigger({
  usagePanel,
  usedTokens,
  budget,
  text,
}: {
  usagePanel: ChatUsagePanelData;
  usedTokens?: number;
  budget: number | null | undefined;
  text: React.ReactNode;
}) {
  const { compactionThreshold } = usagePanel.context;
  const tone = chatContextTone(usedTokens, budget, compactionThreshold);
  const ratio = contextRatio(usedTokens, budget);
  const label =
    usedTokens != null && budget != null && budget > 0
      ? `Usage: ${formatTokensFull(usedTokens)} of ${formatTokensFull(budget)} context budget tokens. Show usage details`
      : 'Show usage details';
  return (
    <Popover>
      <PopoverTrigger asChild>
        <button
          type="button"
          aria-label={label}
          className="ml-auto flex shrink-0 items-center gap-1 whitespace-nowrap rounded-sm text-ods-text-secondary transition-colors text-h6 hover:text-ods-text-primary focus:outline-none focus-visible:text-ods-text-primary focus-visible:ring-2 focus-visible:ring-ods-accent data-[state=open]:text-ods-text-primary"
        >
          <span data-accent="mingo" className="flex shrink-0 items-center" aria-hidden>
            <CircularProgress
              percentage={ratio == null ? 0 : ratio * 100}
              size={14}
              strokeWidth={2}
              showLabel={false}
              color={CHAT_USAGE_TONE_COLOR[tone]}
              trackColor="var(--color-bg-surface-active)"
            />
          </span>
          <span>{text}</span>
        </button>
      </PopoverTrigger>
      <PopoverContent
        side="top"
        align="end"
        sideOffset={8}
        collisionPadding={16}
        // Focus stays in the composer: the panel only shows numbers, there is nothing in it to operate.
        onOpenAutoFocus={event => event.preventDefault()}
        className="w-[360px] max-w-[calc(100vw-32px)] overflow-hidden rounded-md border-ods-border bg-ods-card p-0 text-ods-text-primary"
      >
        <ChatUsagePanel
          data={{ ...usagePanel, context: { ...usagePanel.context, used: usedTokens ?? null, limit: budget ?? null } }}
        />
      </PopoverContent>
    </Popover>
  );
}

/**
 * The inline row, loaded and loading. A size container: the counter reads its width (not the window's), so a narrow chat
 * column drops the counter's words instead of wrapping it onto a second line, and the model name is what gives way.
 */
const MODEL_DISPLAY_ROW_CLASS = '@container flex min-w-0 items-center gap-1 text-h6';
/**
 * The counter's words (" context budget"): shown when the row is wide enough for the whole label, read by screen readers
 * always. The counter itself never wraps, so the row keeps one line and the composer dock one height.
 */
const CONTEXT_BUDGET_WORDS_CLASS = 'sr-only @[26rem]:not-sr-only';
/** The provider's mark: 16px, as the loaded icons. */
const PROVIDER_ICON_BOX_CLASS = 'flex shrink-0 items-center justify-center';

const ModelDisplay = React.forwardRef<HTMLDivElement, ModelDisplayProps>(
  (
    {
      className,
      provider,
      modelName,
      displayName,
      usedTokens,
      contextWindow,
      breakdown,
      hitRatePct,
      inputTokens,
      outputTokens,
      onModelClick,
      modelTooltip,
      modelMenu,
      usagePanel,
      loading = false,
      ...props
    },
    ref,
  ) => {
    // ONE switch: while the model metadata loads (or in the page's loading state) the SAME row draws the provider's
    // mark box (only when the provider has a mark), the name as a bar, and the "context budget" tail as a bar when the
    // loaded row would draw it (once the context window is known).
    const isLoading = useLoadingScope() || loading;
    const icon = getProviderIcon(provider);
    const name = displayName || modelName;
    // v2 spells the counts out ("372 / 50,000 context budget"); classic keeps them short.
    const isV2 = useChatAppearance() === CHAT_APPEARANCE.V2;
    const formatCount = (count: number) => (isV2 ? count.toLocaleString('en-US') : formatTokenCount(count));
    const [menuOpen, setMenuOpen] = React.useState(false);
    // A lock closes the open menu; lifting it does not open it again.
    if (modelMenu?.disabled && menuOpen) setMenuOpen(false);

    if (isLoading) {
      return (
        <div
          ref={ref}
          aria-hidden
          // With a menu the loaded row is the menu's 24px trigger, taller than the name's line: the skeleton holds
          // that height, so the composer under it does not grow when the model lands.
          className={cn(MODEL_DISPLAY_ROW_CLASS, modelMenu && 'min-h-6', className)}
          {...props}
        >
          {icon && (
            <span className={PROVIDER_ICON_BOX_CLASS}>
              <MediaSkeleton.Icon size="sm" />
            </span>
          )}
          <TextLineSkeleton type="h6" className="w-24" />
          {contextWindow != null && <TextLineSkeleton type="h6" className="ml-auto w-32" />}
        </div>
      );
    }

    // The provider icon + model name. With `onModelClick` it is a button (the
    // host's settings, where the model is chosen); the token tail stays text.
    const labelContent = (
      <>
        {icon && <span className={PROVIDER_ICON_BOX_CLASS}>{icon}</span>}
        <span className="truncate font-body">{name}</span>
      </>
    );
    const label = modelMenu ? (
      <ActionsMenuDropdown
        groups={modelMenu.groups}
        mobileDrillDown={modelMenu.mobileDrillDown}
        className={modelMenu.mobileDrillDown ? 'w-60 min-w-0' : undefined}
        variant="overlay"
        side="top"
        align="start"
        sideOffset={4}
        avoidCollisions={false}
        open={menuOpen}
        onOpenChange={open => setMenuOpen(open && !modelMenu.disabled)}
        customTrigger={
          // Disabled by aria only: a lock that lands while the button has focus must not drop it.
          <button
            type="button"
            aria-label={name ? `Chat model: ${name}` : 'Chat model'}
            aria-disabled={modelMenu.disabled || undefined}
            // Figma mingo/model-trigger: a 20px mark, 24px high.
            className="group flex h-6 min-w-0 items-center gap-[var(--spacing-system-xxs)] rounded px-[var(--spacing-system-xxs)] text-ods-text-secondary transition-colors hover:bg-ods-bg-hover hover:text-ods-text-primary focus:outline-none focus-visible:ring-2 focus-visible:ring-ods-accent aria-disabled:cursor-not-allowed aria-disabled:opacity-50 aria-disabled:hover:bg-transparent aria-disabled:hover:text-ods-text-secondary data-[state=open]:bg-ods-bg-active data-[state=open]:text-ods-text-primary"
          >
            {icon && <span className={cn(PROVIDER_ICON_BOX_CLASS, '[&_svg]:size-5')}>{icon}</span>}
            <span className="truncate font-body">{name}</span>
            <Chevron02DownIcon
              aria-hidden
              size={16}
              className="shrink-0 transition-transform group-data-[state=open]:rotate-180"
            />
          </button>
        }
      />
    ) : onModelClick ? (
      <button
        type="button"
        onClick={onModelClick}
        className="flex min-w-0 items-center gap-1 rounded-sm text-ods-text-secondary transition-colors hover:text-ods-text-primary focus:outline-none focus-visible:text-ods-text-primary focus-visible:ring-2 focus-visible:ring-ods-accent"
      >
        {labelContent}
      </button>
    ) : modelTooltip ? (
      // A tooltip needs one element to anchor to.
      <span className="flex min-w-0 items-center gap-1">{labelContent}</span>
    ) : (
      // Neither: the same two spans the row always had.
      labelContent
    );
    const labelWithTooltip =
      modelTooltip && !modelMenu ? (
        <TooltipProvider delayDuration={300}>
          <Tooltip>
            <TooltipTrigger asChild>{label}</TooltipTrigger>
            <TooltipContent side="top" align="start">
              {modelTooltip}
            </TooltipContent>
          </Tooltip>
        </TooltipProvider>
      ) : (
        label
      );

    // Inline pill: provider icon + model name + "X / Y context budget".
    // `contextWindow` is the agent's context budget, not the model's window:
    // the chat's memory is compacted before it fills, so the tail says how
    // close the chat is to that. It renders as soon as the budget is known
    // (typically from the first `message-metadata` chunk); `usedTokens` lags
    // by a tick — it only becomes non-null after the first usage chunk, so
    // the tail shows "— / 150K context budget" until then.
    const tailText = (budget: number | null | undefined) => (
      <>
        {usedTokens != null ? formatCount(usedTokens) : '—'}
        {isV2 ? ' / ' : '/'}
        {budget != null && budget > 0 ? formatCount(budget) : '—'}
        <span className={CONTEXT_BUDGET_WORDS_CLASS}> context budget</span>
      </>
    );

    // With the Usage panel the counter waits for a figure too: while the budget and the usage are both unknown (no
    // chat open, a new chat before its first figures) it would read "— / — context budget", so it is not drawn, and
    // the panel it opens is out of reach until then.
    const panelBudget = usagePanel ? (contextWindow ?? usagePanel.context.limit) : null;
    const panelHasFigure = usedTokens != null || (panelBudget != null && panelBudget > 0);

    const inline = (
      <div ref={ref} className={cn(MODEL_DISPLAY_ROW_CLASS, 'text-ods-text-secondary', className)} {...props}>
        {labelWithTooltip}
        {usagePanel
          ? panelHasFigure && (
              <UsagePanelTrigger
                usagePanel={usagePanel}
                usedTokens={usedTokens}
                budget={panelBudget}
                text={tailText(panelBudget)}
              />
            )
          : contextWindow != null && (
              <TooltipProvider delayDuration={300}>
                <Tooltip>
                  <TooltipTrigger asChild>
                    <span className="ml-auto shrink-0 whitespace-nowrap opacity-70 text-h6">
                      {tailText(contextWindow)}
                    </span>
                  </TooltipTrigger>
                  <TooltipContent side="top" align="end">
                    {CONTEXT_BUDGET_HINT}
                  </TooltipContent>
                </Tooltip>
              </TooltipProvider>
            )}
      </div>
    );

    // Without a breakdown there's no story to tell on hover — return the
    // bare inline so we don't add a stray pointer cursor / accessibility
    // chrome on chat surfaces that don't capture cross-call usage.
    // With the Usage panel the counter opens the panel on click; a hover card on the same row would be a second popup.
    if (usagePanel || !hasAnyBreakdownRow(breakdown)) return inline;

    return (
      <HoverCard openDelay={150} closeDelay={100}>
        <HoverCardTrigger asChild>
          <div className="cursor-help">{inline}</div>
        </HoverCardTrigger>
        <HoverCardContent
          className={cn('w-80 p-3', 'border-ods-border bg-ods-card text-ods-text-primary')}
          align="end"
          sideOffset={6}
        >
          <div className="mb-2 font-semibold text-ods-text-primary text-h6">Token breakdown</div>
          {/* Answer-call row — uses the SAME pretty model name as the
              inline pill, plus the input/output split that doesn't fit
              in the inline view. */}
          <BreakdownRow label={`Answer (${name ?? 'model'})`} input={inputTokens} output={outputTokens} isAnswer />
          {breakdown.haikuRewriter && (
            <BreakdownRow
              label="Query rewriter (Haiku)"
              input={breakdown.haikuRewriter.input}
              output={breakdown.haikuRewriter.output}
            />
          )}
          {breakdown.haikuClassifier && (
            <BreakdownRow
              label="Intent classifier (Haiku)"
              input={breakdown.haikuClassifier.input}
              output={breakdown.haikuClassifier.output}
            />
          )}
          {breakdown.haikuSummarizer && (
            <BreakdownRow
              label="History summarizer (Haiku)"
              input={breakdown.haikuSummarizer.input}
              output={breakdown.haikuSummarizer.output}
            />
          )}
          {typeof hitRatePct === 'number' && hitRatePct > 0 && (
            <div className="mt-2 border-t border-ods-border pt-2 text-ods-text-secondary text-h6">
              Prompt-cache hit: {hitRatePct}% of answer input
            </div>
          )}
        </HoverCardContent>
      </HoverCard>
    );
  },
);

function BreakdownRow({
  label,
  input,
  output,
  isAnswer,
}: {
  label: string;
  input?: number;
  output?: number;
  isAnswer?: boolean;
}) {
  return (
    <div className="flex items-center justify-between py-1 text-h6">
      <span className={cn('text-ods-text-secondary', isAnswer && 'font-medium text-ods-text-primary')}>{label}</span>
      <span className="tabular-nums text-ods-text-secondary">
        {input != null ? formatTokenCount(input) : '—'} in / {output != null ? formatTokenCount(output) : '—'} out
      </span>
    </div>
  );
}

ModelDisplay.displayName = 'ModelDisplay';

export { ModelDisplay };
