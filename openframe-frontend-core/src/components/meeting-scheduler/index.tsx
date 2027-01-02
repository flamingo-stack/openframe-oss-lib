/* oxlint-disable flamingo/no-page-back -- a step inside the booking, from its form to its calendar, which has no address */
'use client';

/**
 * `<HubSpotMeetingScheduler />` — natively-branded booking flow over the
 * HubSpot Meetings scheduler, rendered entirely with ODS primitives (no
 * iframe, no third-party chrome, no scripts). Data flows exclusively through
 * a HOST PROXY (`GET {apiBaseUrl}/api/meetings/availability`,
 * `POST {apiBaseUrl}/api/meetings/book`) — the widget has zero HubSpot
 * knowledge and no secrets; see `docs/EMBEDDING_HUBSPOT_MEETINGS.md` for the
 * endpoint contract a host must serve (external embedders proxy through
 * their own backend — the book route is IP-rate-limited and bot-gated).
 *
 * LAYOUT (Calendly-anatomy, conversion-first): one bordered card, two
 * panels. Left/top — the CONTEXT panel: an optional host-level back edge
 * (`onBack`), host identity (avatar + name + title from
 * `availability.hosts`), meeting title/description, duration chips (the
 * duration choice lives here, NOT as a wizard step — the visitor always
 * lands straight on the calendar), and the resolved timezone.
 * Right/bottom — the ACTION panel: calendar + time slots (first available
 * day auto-selected so slots are visible immediately), then the details
 * form, then the confirmation. On the slot step that panel splits again —
 * calendar column, then times column — each carrying its own heading (owned
 * by `SlotPicker`, so loading and loaded agree). Panels stack on mobile.
 *
 * Two modes, one component:
 *  - SSR mode: pass `initialAvailability` (host-fetched) — the
 *    zone-independent shell (context panel, calendar) renders server-side;
 *    slot TIME labels wait for the client zone resolution (deterministic
 *    first paint, no hydration mismatch), and availability is refetched
 *    unconditionally after mount (the seed is scaffolding for a 60s-volatile
 *    resource, not truth).
 *  - Client mode: omit the seed — skeleton + self-fetch on mount.
 *
 * State machine: slot → details → confirmed, with a back edge, a "book
 * another" reset, and a `submitting` lock as the double-booking guard.
 * `flow="details-first"` (opt-in, campaign landing pages) inverts it: the
 * form is step ONE and renders alone, the slot click submits the frozen
 * answers, and a details error routes back to the repopulated form — see
 * `SCHEDULER_FLOW_PRESETS` and the `detailsFirst` branches below.
 */

import { useCallback, useEffect, useId, useMemo, useRef, useState } from 'react';
import type { ComponentType, ReactNode } from 'react';
import { useIsHydrated } from '../../hooks/ui/use-is-hydrated';
import { completeFormRescue } from '../../hooks/use-form-rescue';
import { useHumanitySignals } from '../../hooks/use-humanity-signals';
import { BOOKING_IN_FLIGHT_MESSAGE, useMeetingBooking } from '../../hooks/use-meeting-booking';
import { useToast } from '../../hooks/use-toast';
import {
  blocksNativeBooking,
  bookingContextFields,
  type BookingConfirmation,
  type MeetingAvailability,
  type MeetingBookingErrorCode,
  type MeetingHost,
  type SchedulingLink,
} from '../../schemas/meeting-booking-schema';
import { cn } from '../../utils/cn';
import { FORM_RESCUE_ATTEMPT_FIELD, type FormRescueDefinition } from '../../utils/form-rescue';
import { formatDurationCompact, formatDateWithTimezone, VIEWER_TIMEZONE } from '../../utils/format';
import { StepBackButton } from '../layout/step-back-button';
import { LoadingRegion } from '../loading/loading-region';
import { Alert, AlertDescription, Button, ModalV2, ModalV2Content, ModalV2Header, ModalV2Title } from '../ui';
import { LOADING_NOOP, LoadingWhen, useLoadingScope } from '../ui/loading-scope';
import { BookingForm, DEFAULT_SUBMIT_LABEL, type BookingFieldRow, type BookingFormProps } from './booking-form';
import { Confirmation } from './confirmation';
import { SchedulerContextPanel } from './context-panel';
import { SchedulerModalHeader } from './modal-header';
import { SlotPicker, dayKeyInZone } from './slot-picker';

/**
 * Visitor-facing copy per booking-error code. Everything except SLOT_TAKEN
 * surfaces as an error TOAST at submit time, and ONLY as a toast (owner
 * decision 2026-08-27 — no inline duplicate; hosts must mount the lib
 * Toaster, as every hub platform does globally). SLOT_TAKEN renders above
 * the calendar instead: its recovery flow returns the visitor there. An
 * unrecognized code (newer host than widget) falls back to the VALIDATION
 * copy — fail-safe, never blank.
 */
const BOOKING_ERROR_COPY: Record<Exclude<MeetingBookingErrorCode, 'SLOT_TAKEN'>, string> = {
  INVALID_EMAIL:
    'That email address was rejected by our scheduling system — please use a real, reachable address (work email works best).',
  VALIDATION:
    'Please double-check your details — especially that the email address is real and reachable — and try again.',
  TEMPORARILY_UNAVAILABLE: 'Scheduling is briefly unavailable — please try again in a minute.',
  MEETING_UNAVAILABLE: 'This meeting type has reached its booking limit for today — try another time or contact us.',
  LINK_GONE: 'This meeting type is no longer available.',
};

export interface HubSpotMeetingSchedulerProps {
  /** Directory id of the meeting link (from the host's `/api/meetings` payload). */
  meetingId: string;
  /** Endpoints prefix, default '' (same-origin `/api/meetings/*`) — FaqSection precedent. */
  apiBaseUrl?: string;
  /** SSR-mode seed (host-fetched). Omitted → client mode (self-fetch on mount). */
  initialAvailability?: MeetingAvailability;
  /** Meeting title shown in the context panel (host page owns the h1). */
  title?: string;
  /** Short description under the title in the context panel. */
  description?: string | null;
  /** Override the hosts shown (defaults to `availability.hosts`). */
  hosts?: MeetingHost[];
  /** Pin the DISPLAY zone (rendering only — never sent upstream, never a cache key). */
  displayTimezone?: string;
  /** The link's public HubSpot booking URL — the "Open in HubSpot" escape hatch target. */
  fallbackUrl?: string;
  /**
   * Host-level exit, rendered as a back edge at the top of the context panel
   * (and in the loading skeleton, so it doesn't pop in). This is "leave the
   * scheduler", NOT the details step's back edge — it is suppressed once a
   * slot is chosen so only one Back is ever on screen. Omit it and no back
   * affordance renders at all.
   */
  onBack?: () => void;
  onBooked?: (b: BookingConfirmation) => void;
  /**
   * What the visitor sees: the step, or `'unavailable'` when the degraded box
   * replaces the flow (the load failed, or the link cannot be booked natively).
   * Reported on mount and on every change. For a host that shows something
   * beside the card at some stages only (a landing page's explore nudge).
   */
  onStageChange?: (stage: SchedulerStage) => void;
  className?: string;
  /**
   * Panel order.
   *
   * `'slot-first'` (default, unchanged): calendar → details → confirmed.
   * `'details-first'`: the form comes FIRST and the slot click submits the
   * already-validated payload. Campaign landing pages use it, where "tell us
   * about your setup, then pick a time" is the conversion shape.
   *
   * This is not a cosmetic swap — see the flow-dependent branches below. It is
   * opt-in precisely so `slot-first` stays byte-identical.
   */
  flow?: SchedulerFlow;
  /**
   * Replace the details panel — step ONE under `flow="details-first"`, step two
   * otherwise — with a host-supplied form. It receives exactly what the built-in
   * one does, so the injected form keeps the widget's contract: the deferred
   * schema, the honeypot and elapsed-ms signals, the verbatim consent block, the
   * `onSubmit` handoff and the `isSubmitting` lock.
   *
   * The intended shape is a THIN wrapper that re-renders `BookingForm` with
   * `fieldRows` (a layout re-arrangement, all machinery reused), not a
   * hand-written form. Anything reimplementing the contract loses the bot
   * protection and the consent guarantees.
   *
   * A COMPONENT type, not a render callback: React then owns its identity, so
   * it reconciles across steps and keeps its own state instead of remounting —
   * and the honeypot `ref` rides through as a normal prop.
   *
   * Defaults to the built-in form, so every existing embed is untouched.
   */
  detailsForm?: ComponentType<BookingFormProps>;
  /**
   * The DATA form of the same override: `fieldRows`, a host consent row and
   * per-field display copy, spread onto whichever form renders. Serialisable,
   * so a Server Component can pass it across the RSC boundary where a component
   * cannot. `answers` are what the page took outside the form (a choice made
   * higher up the page), written into questions the visitor has not answered.
   * `context` is what the page learned outside the link's questions, shown in the
   * form and sent with the booking (`BookingContext`); `contextSlot` is the space the
   * form keeps for it from its first paint.
   */
  detailsFormProps?: Pick<
    BookingFormProps,
    | 'fieldRows'
    | 'optionalFields'
    | 'consent'
    | 'fieldCopy'
    | 'deniedEmailDomains'
    | 'answers'
    | 'context'
    | 'contextSlot'
  >;
  /** Form rescue for the details form (`RESCUE_FORMS.meetingBooking`). OPT-IN:
   *  omitted or `null` saves nothing. */
  rescue?: FormRescueDefinition | null;
  /**
   * How the card is drawn.
   *
   * `'card'` (default, unchanged): the scheduler card - context panel beside
   * (or over) the calendar, as every page embed has it.
   * `'modal'`: the onboarding "Book an Onboarding Call" window: the host strip
   * with the length on its right, the timezone row, then the calendar beside
   * a single column of times, and Continue in a footer under the card (with
   * Cancel beside it on a phone, where the window has no X). A time is
   * CHOSEN, not submitted: Continue moves to the details form. Opt-in, so
   * every existing embed keeps the card byte for byte; `details-first` has
   * no modal arrangement and ignores it.
   */
  layout?: SchedulerLayout;
}

export type SchedulerLayout = 'card' | 'modal';

type Step = 'slot' | 'details' | 'confirmed';
/** `onStageChange`'s value: a step, or the degraded box that replaces the flow. */
export type SchedulerStage = Step | 'unavailable';

/** Values collected at the details step, held until a slot picks the instant. */
type StashedDetails = {
  payload: Record<string, unknown>;
  /** Humanity signals captured while the form (and its honeypot) was mounted. */
  signals: Record<string, string | number>;
};

/** Context-panel geometry — ONE definition for the loaded card and the
 *  loading skeleton, which is what keeps the two footprint-identical. */
const CONTEXT_PANEL_CLASS =
  'p-[var(--spacing-system-l)] shrink-0 content-lg:w-[280px] border-b content-lg:border-b-0 content-lg:border-r border-ods-border content-lg:min-h-0 content-lg:overflow-y-auto';

/**
 * Action panel: the elastic half, scrolling inside the fixed card.
 *
 * Padded only from `lg`. Below it the calendar and times are separate sections
 * with a divider between them, and each pads itself — one padding here would
 * inset that divider from the card's edges instead of letting it run the full
 * width the way every other rule in this card does.
 */
const ACTION_PANEL_CLASS = 'flex-1 min-w-0 flex flex-col content-md:min-h-0 content-lg:p-[var(--spacing-system-l)]';

/**
 * The action panel's inset for the steps that are ONE block — details,
 * confirmation, the slot step's error line.
 *
 * The panel itself is padded only from `lg`, because below that the slot step
 * is two sections with a rule between them and each pads itself: one padding
 * on the panel would inset that rule instead of letting it run the card's full
 * width, the way every other rule here does. Every step that is NOT split into
 * sections has to bring the same inset with it — without it the form ran edge
 * to edge on tablet, its inputs touching the card's border.
 *
 * `content-md:min-h-0 content-md:overflow-y-auto` comes with it: from `md` up the card states
 * a height, and these steps have no inner scroller of their own the way the
 * times column does, so this is where a long form gets to scroll instead of
 * being cut off at the card's edge.
 */
const PANEL_STEP_CLASS = 'p-[var(--spacing-system-l)] content-md:min-h-0 content-md:overflow-y-auto content-lg:p-0';
/** A step's panel: the inset above on a column that fills the action side. */
const STEP_PANEL_CLASS = cn('flex flex-1 flex-col', PANEL_STEP_CLASS);

/**
 * The widget's height on desktop: a FIXED 380px, and the ONLY size the whole
 * card states.
 *
 * A floor was not enough. Every stage has a different natural height — the
 * context panel with two hosts ~340, the calendar column ~290, a degraded
 * stage two lines — so `min-height` only pinned the SHORT ones and let the
 * tall one push the wrapper, which is exactly the screen-shake this removes.
 * With a fixed height the box is stated once and nothing inside can move it;
 * anything taller scrolls in place.
 *
 * The elastic half derives from it: the panel passes it to the slot row and
 * the times column scrolls inside what is left. The calendar does not stretch
 * — a date grid has a size, and stretching one is how a month turns into
 * page-tall bands the moment a layout stops pinning a height. It states a
 * WIDTH (`CALENDAR_W`) and its square cells make it as tall as it is wide;
 * that width is chosen to fit inside this number, and the two are checked
 * against each other in one place rather than three.
 *
 * Six week rows, always — `fixedWeeks` — is why a height can be stated at all:
 * a 5-week month and a 6-week month occupy the same box, so paging the
 * calendar cannot resize the card.
 *
 * Exported because the stability has to survive OUTSIDE the card too: a host
 * that swaps the scheduler in and out of a slot (the onboarding "Book a call"
 * promo does exactly that) reserves the same box for whatever it shows
 * instead, so the swap moves nothing below it.
 *
 * Goes on the BORDERED element, always. Under `box-sizing: border-box` the
 * declared height swallows the 1px edges, so a card that carries the border
 * and a host box that carries its own both come out at exactly 380 — put it on
 * an inner wrapper instead and the border lands OUTSIDE the 380, making that
 * card 2px taller than everything it is supposed to match.
 *
 * TWO numbers, because the card has two shapes: 380 as a sidebar beside the
 * calendar (`lg`), 550 as a header strip over it (`md`). Phones get neither —
 * there a card the height of the hand holding it is the right answer and the
 * page is the scroller.
 *
 * A host that reserves this box owes it one thing: content that ADAPTS to the
 * height rather than assuming it. The onboarding promo does it by letting its
 * video take the leftover space at 16:9; a stand-in that just stacks fixed
 * blocks will overflow the shorter of the two.
 */
export const MEETING_SCHEDULER_H = 'content-md:h-[34.375rem] content-lg:h-[23.75rem]';

/**
 * The box for `flow="details-first"`'s CALENDAR and confirmation stages (and its
 * degraded stand-in), 638px from `md` (`4904:118213`), 812px on phones (the
 * calendar stage's natural height at 375px: header strip + six fixed weeks +
 * the 9.75rem chip cap). Fixed, not a floor, for the slot-first reason: the
 * times column scrolls inside a stated height.
 *
 * The FORM stage is NOT boxed. It renders at its natural height, so every
 * question the HubSpot link declares is on the page instead of scrolling inside
 * a card cut off mid-consent. What keeps that from jumping is the form's own
 * footprint discipline: the SSR seed renders the real form on first paint, and
 * the cold-start `BookingForm` (its own loading form) draws the same rows through the same grid.
 *
 * Hosts read it through `SCHEDULER_FLOW_PRESETS[flow].height`, never directly.
 */
export const MEETING_SCHEDULER_DETAILS_FIRST_H = 'h-[50.75rem] content-md:h-[39.875rem]';

export type SchedulerFlow = 'slot-first' | 'details-first';

/** The flow every existing embed gets — the ONE spelling of the default. */
export const DEFAULT_SCHEDULER_FLOW: SchedulerFlow = 'slot-first';

/**
 * What differs between the two flows as DATA — first step, the box a host
 * reserves, the form's submit copy. Exported so a host that swaps the card in
 * and out reads `SCHEDULER_FLOW_PRESETS[flow].height` instead of re-deriving
 * the pairing. The behavioural branches (lock, back edge, error routing) stay
 * in the component: they are logic, not configuration.
 */
export const SCHEDULER_FLOW_PRESETS: Record<
  SchedulerFlow,
  { initialStep: Exclude<Step, 'confirmed'>; height: string; submitLabel: string; footerNote?: string }
> = {
  'slot-first': { initialStep: 'slot', height: MEETING_SCHEDULER_H, submitLabel: DEFAULT_SUBMIT_LABEL },
  'details-first': {
    initialStep: 'details',
    height: MEETING_SCHEDULER_DETAILS_FIRST_H,
    submitLabel: 'Continue',
    footerNote: 'Next step: pick a slot that works. Calendar invite lands right after.',
  },
};

/**
 * The two-panel card's box, shared verbatim by the loading skeleton and the
 * loaded card so neither can drift from the other.
 *
 * The height is applied per flow (`SCHEDULER_FLOW_PRESETS[flow].height`); what this adds is the
 * flex column that makes them work. On TABLET the height is stated for the
 * same reason the desktop one is: a CEILING only pins the tall stages. The short ones — the empty
 * month ("No available times in September"), a five-week month, the cold-start
 * skeleton — each settled at their own natural height, so paging a month or
 * waiting out a fetch resized the card under the visitor. Stating the height
 * makes every stage the same box and moves the variation inside, where the
 * times column already scrolls.
 *
 * 550, not the mock's 498: the mock draws one host and no timezone field, and
 * a real link has two hosts and a zone the visitor must be able to change.
 * That is ~55px of content the mock never budgeted for, and the month below it
 * is what would otherwise pay for it.
 *
 * The strip is `shrink-0`, so what is left goes to the slot row, which spends
 * it on a calendar sized to fit (no scroll) and a times list that scrolls on
 * its own.
 *
 * `content-md:flex content-md:flex-col` is what makes that possible at all. A stated height on
 * a plain block only clips (this card is `overflow-hidden` for its corners) —
 * it is the flex column plus the inner wrapper's `min-h-0` that lets the
 * content shrink into the height instead of being cut off by it.
 */
const CARD_CLASS = cn(
  'overflow-hidden rounded-md border border-ods-border bg-ods-card',
  'content-md:flex content-md:flex-col',
  // The height is NOT baked in any more: it is chosen per flow at each render
  // site (`cardClass`), because details-first needs a taller box and both
  // constants are module scope.
);

/** Context strip over action panel, side by side from `lg`. `content-md:flex-1
 *  content-md:min-h-0` is the pair that makes it exactly as tall as the card states —
 *  grow into a stated height that content does not reach, shrink into one it
 *  overruns — so neither a short stage nor a long one changes the box. */
const CARD_INNER_CLASS = 'flex flex-col content-md:min-h-0 content-md:flex-1 content-lg:h-full content-lg:flex-row';

/** The two-line stages (load failure, "booked on HubSpot") — the SAME box as
 *  the booking card, because these are stages of one widget in one slot and a
 *  stage that collapses to two lines would snap the page shut under the
 *  visitor. Their content is centred in it and scrolls if a message ever
 *  outgrows it. */
const CARD_DEGRADED_CLASS = cn(
  'flex flex-col items-start gap-[var(--spacing-system-m)] rounded-md border border-ods-border bg-ods-card p-[var(--spacing-system-lf)]',
  'content-md:justify-center content-md:overflow-y-auto',
);

/**
 * The two-line stages of the card (load failure, "booked on HubSpot", a host's
 * own "calendar unavailable") — ONE shape, exported so a host renders its
 * fallback in the same box instead of re-typing the chrome. The box is the
 * FLOW's: a host names the flow it would have mounted and the height follows
 * from {@link SCHEDULER_FLOW_PRESETS}, so the pairing is never re-derived.
 */
export function SchedulerDegradedCard({
  flow = DEFAULT_SCHEDULER_FLOW,
  className,
  message,
  action,
  children,
}: {
  flow?: SchedulerFlow;
  className?: string;
  /** The one line the stage says, in the card's own type — so a host's fallback never picks a different scale. */
  message?: string;
  /** The one way out (the escape hatch, or a host's own link). */
  action?: ReactNode;
  children?: ReactNode;
}) {
  return (
    <div className={cn(CARD_DEGRADED_CLASS, SCHEDULER_FLOW_PRESETS[flow].height, className)}>
      {message && <p className="text-ods-text-secondary text-h6">{message}</p>}
      {action}
      {children}
    </div>
  );
}

/**
 * Fail-closed gate: a link with a REQUIRED question no control can answer (a
 * file upload), or whose consent block is malformed, must NOT render a
 * half-working native form (a silently dropped required question or missing
 * consent copy is worse than no native form) — the escape hatch takes over.
 * An unfamiliar question TYPE is not a reason: it resolves to the nearest
 * control (`resolveFormFieldControl`), so one new HubSpot type can no longer
 * take the whole booking form down.
 */
function isNativelyBookable(availability: MeetingAvailability): boolean {
  if (availability.formFields.some(blocksNativeBooking)) return false;
  const consent = availability.legalConsent;
  if (consent) {
    if (typeof consent.processingConsentText !== 'string') return false;
    if (!Array.isArray(consent.communicationConsentCheckboxes)) return false;
  }
  return true;
}

/**
 * The modal layout's frame: the content card and, under it, the footer row.
 * No stated height - the window is as tall as the step (the calendar states
 * its own, see the slot picker), and the modal around it scrolls if the form
 * ever outgrows the screen.
 */
const MODAL_STACK_CLASS = 'flex flex-col gap-[var(--spacing-system-l)]';
const MODAL_CARD_CLASS = 'flex flex-col overflow-hidden rounded-md border border-ods-border bg-ods-card';
const MODAL_STEP_CLASS = 'flex flex-col p-[var(--spacing-system-m)]';
const NOOP_SUBMIT = () => Promise.resolve();

/** The modal's form draws the name pair first and the email under it, as its design does. */
const MODAL_FIELD_ROWS: BookingFieldRow[] = [[{ name: 'firstName' }, { name: 'lastName' }], [{ name: 'email' }]];

const MODAL_PRIMARY_CLASS = 'flex-1 content-md:min-w-[15.5rem] content-md:flex-none';

/**
 * The action row under the card: the step's primary on the right and, on a
 * phone, Cancel beside it (the window has no X there). On the calendar the
 * primary is Continue; on the form it is the form's own submit, drawn here and
 * wired to the form by id so the actions sit under the card, not inside it.
 */
function ModalFooter({ onCancel, primary }: { onCancel?: () => void; primary: ReactNode }) {
  return (
    <div className="flex gap-[var(--spacing-system-l)] content-md:justify-end">
      {onCancel && (
        <Button variant="outline" onClick={onCancel} className="flex-1 content-md:hidden">
          Cancel
        </Button>
      )}
      {primary}
    </div>
  );
}

/**
 * The card's wrappers at a step: ONE derivation for the loaded card and its skeleton.
 *
 * The card states ONE height and everything inside derives from it (see
 * `MEETING_SCHEDULER_H`). details-first's tallest stage is the form, so it gets
 * its own fixed pair rather than a floor: a floor was tried before and let the
 * tall stage push the wrapper.
 *
 * details-first's form stage grows with the link's questions (see
 * MEETING_SCHEDULER_DETAILS_FIRST_H); every other stage keeps the stated box.
 * `cn` is tailwind-merge-backed and last-wins, so the host `className` comes
 * last: a host's own `h-*` stays reachable.
 */
function schedulerCardClasses(flow: SchedulerFlow, step: Step, className?: string) {
  const detailsFirst = flow === 'details-first';
  const formOnly = detailsFirst && step === 'details';
  const boxed = !formOnly;
  return {
    formOnly,
    cardClass: cn(
      CARD_CLASS,
      boxed ? SCHEDULER_FLOW_PRESETS[flow].height : 'content-md:h-auto',
      detailsFirst && 'flex flex-col',
      formOnly && 'bg-ods-bg',
      className,
    ),
    /** details-first states a height on phones too (see MEETING_SCHEDULER_DETAILS_FIRST_H), so
     *  the wrappers that let content shrink into a stated height run at every width there. */
    innerClass: cn(CARD_INNER_CLASS, detailsFirst && boxed && 'min-h-0 flex-1'),
    actionPanelClass: cn(ACTION_PANEL_CLASS, detailsFirst && boxed && 'min-h-0 overflow-y-auto'),
    stepPanelClass: cn(STEP_PANEL_CLASS, detailsFirst && boxed && 'min-h-0 overflow-y-auto'),
  };
}

export function HubSpotMeetingScheduler({
  meetingId,
  apiBaseUrl = '',
  initialAvailability,
  title,
  description,
  hosts,
  displayTimezone,
  fallbackUrl,
  onBack,
  onBooked,
  onStageChange,
  className,
  flow = DEFAULT_SCHEDULER_FLOW,
  detailsForm: DetailsForm = BookingForm,
  detailsFormProps,
  rescue = null,
  layout = 'card',
}: HubSpotMeetingSchedulerProps) {
  const {
    availability,
    isLoadingAvailability,
    isFetchingAvailability,
    availabilityError,
    monthOffset,
    setMonthOffset,
    refetchAvailability,
    book,
    isSubmitting,
  } = useMeetingBooking({ meetingId, apiBaseUrl, initialAvailability });
  // A cold start: in a loading scope, or no month in the cache yet. Every part draws its own skeleton in the SAME
  // tree as the loaded card (`loading`), so nothing remounts or shifts when the month lands.
  const inScope = useLoadingScope();
  const coldStart = inScope || (isLoadingAvailability && !availability);

  const detailsFirst = flow === 'details-first';
  // The modal arrangement is slot-first's only: details-first keeps the card.
  const modal = layout === 'modal' && !detailsFirst;
  const modalFormId = useId();
  // The modal's submit sits outside the form and follows what the form reports.
  const [modalFormValid, setModalFormValid] = useState(false);

  // Zone resolution happens POST-mount (Intl) unless the embedder pins one —
  // the initial (server) render stays deterministic; time labels appear once
  // a zone exists.
  //
  // Priority, unchanged: the visitor's own pick (the panel's zone selector) >
  // the embedder's `displayTimezone` > the browser's resolved zone. Only the
  // last of the three is client-only, so `useIsHydrated` is the whole reason
  // this could not be computed during render — with that gate stated directly,
  // the zone is DERIVED and the effect that used to publish it (a setState in
  // an effect body, and a dead render for every mount) is gone.
  const hydrated = useIsHydrated();
  const [pickedTimezone, setTimezone] = useState<string | null>(null);
  const resolvedLocalTimezone = useMemo(() => {
    if (!hydrated) return null;
    try {
      return Intl.DateTimeFormat().resolvedOptions().timeZone || 'UTC';
    } catch {
      return 'UTC';
    }
  }, [hydrated]);
  const timezone = pickedTimezone ?? displayTimezone ?? resolvedLocalTimezone;

  const preset = SCHEDULER_FLOW_PRESETS[flow];
  const [step, setStep] = useState<Step>(preset.initialStep);
  // The same predicates, in the same order, as the degraded returns below: a
  // cold load is still the current step; a failed load or a link the form cannot
  // reproduce is the degraded box.
  const stage: SchedulerStage =
    !coldStart && (Boolean(availabilityError) || !availability || !isNativelyBookable(availability))
      ? 'unavailable'
      : step;
  // Reported from an effect, not beside each `setStep`: the stage moves in several
  // places (one of them during render, on a link swap), and a host setState run
  // from this component's render is a cross-component update. The ref keeps an
  // inline host callback from re-firing on every render; it is written in an
  // effect, never during render.
  const onStageChangeRef = useRef(onStageChange);
  useEffect(() => {
    onStageChangeRef.current = onStageChange;
  });
  useEffect(() => {
    // A loading scope reports nothing: nothing in it writes.
    if (inScope) return;
    onStageChangeRef.current?.(stage);
  }, [stage, inScope]);
  // State, not a ref: the link-swap reset below writes it DURING RENDER, and
  // this file's own rule forbids writing a ref there. "Frozen" means written
  // once at Continue, not `useRef`.
  const [stash, setStash] = useState<StashedDetails | null>(null);
  /** Synchronous in-flight lock for the details-first slot click — see `onSelectSlot`. */
  const inFlightRef = useRef(false);
  /** details-first: a slot's POST is in flight. The ref covers the frame before
   *  `isSubmitting` renders true, so every guard reads both. */
  const postInFlight = useCallback(
    () => detailsFirst && (isSubmitting || inFlightRef.current),
    [detailsFirst, isSubmitting],
  );

  /**
   * details-first step ONE is the form and nothing else — the mock
   * (`4904:117130`) draws no context panel beside it, and paints the card on the
   * page ground so the fields read as the raised elements. The panel (host,
   * fixed length, timezone, and the Back edge to this form) belongs to the
   * calendar step, exactly as slot-first has always drawn it.
   */
  const formOnly = detailsFirst && step === 'details';
  const [pickedDurationMs, setDurationMs] = useState<number | null>(null);
  const [pickedDay, setSelectedDay] = useState<string | null>(null);
  const [selectedSlot, setSelectedSlot] = useState<number | null>(null);
  const [confirmation, setConfirmation] = useState<BookingConfirmation | null>(null);
  const [bookingError, setBookingError] = useState<MeetingBookingErrorCode | null>(null);

  const { honeypotInputProps, getSignals, resetSignals } = useHumanitySignals();
  const { toast } = useToast();

  // Reset the machine when the host switches links. Adjusted while rendering —
  // React's documented pattern for a prop-driven reset — so the swapped-in link
  // never paints a frame of the previous link's chosen day, slot or
  // confirmation. The ref counter stays in an effect: a ref must not be written
  // during render.
  const autoAdvanceCount = useRef(0);
  const [machineFor, setMachineFor] = useState(meetingId);
  if (machineFor !== meetingId) {
    setMachineFor(meetingId);
    setStep(preset.initialStep);
    setDurationMs(null);
    setSelectedDay(null);
    setSelectedSlot(null);
    setConfirmation(null);
    setBookingError(null);
    // Clearing the stash is load-bearing: otherwise the swapped-in link would
    // POST the PREVIOUS link's answers, against a schema the server rebuilds
    // from the new link's metadata.
    setStash(null);
  }
  useEffect(() => {
    autoAdvanceCount.current = 0;
  }, [meetingId]);

  // Memoised because the `??` fallback minted a NEW array on every
  // render, which made the memo below re-run every time — i.e. do nothing.
  const durations = useMemo(() => availability?.durationsMs ?? [], [availability?.durationsMs]);
  const shownHosts = hosts ?? availability?.hosts ?? [];

  // Default to the first offered duration — the visitor lands straight on
  // the calendar; duration is a context-panel chip, not a wizard step.
  // Derived, not stored: "no explicit pick yet" already means "the first one
  // offered", so the effect that used to write that back into state was a
  // second render pass for a value the first render could name — and the frame
  // in between was the empty calendar this default exists to avoid.
  const durationMs = pickedDurationMs ?? durations[0] ?? null;

  const slots = useMemo(() => {
    if (!availability || durationMs == null) return [];
    return availability.slotsByDurationMs[String(durationMs)] ?? [];
  }, [availability, durationMs]);

  // Auto-select the first day WITH SLOTS IN THE VISIBLE MONTH (once the zone
  // is known) so the visitor sees concrete times immediately — never a dead
  // "pick a day" state, and NEVER a day from another month than the calendar
  // shows (HubSpot's monthOffset payloads can carry near-term slots outside
  // the requested month — the visible grid is the authority).
  //
  // Derived, with the visitor's own pick winning for as long as it is still one
  // of the days on offer. Every input — the slots, the visible month, the zone
  // — is available while rendering, so publishing this from an effect only
  // guaranteed that each of those changes committed one dead "pick a day" frame
  // before the calendar filled itself in.
  const selectedDay = useMemo(() => {
    if (step !== 'slot' || !timezone) return pickedDay;
    /* oxlint-disable-next-line react/purity -- Older than the rule: Oxlint's React Compiler reads components
     * ESLint's gave up on (2026-12-31). Fixing it changes how a live component renders, so do it when you work on
     * this component. */
    const now = new Date();
    const visible = new Date(now.getFullYear(), now.getMonth() + monthOffset, 1);
    const monthPrefix = `${visible.getFullYear()}-${String(visible.getMonth() + 1).padStart(2, '0')}`;
    const inMonth = slots.filter(ms => dayKeyInZone(ms, timezone).startsWith(monthPrefix));
    if (inMonth.length === 0) {
      // Nothing this month — a pick left over from a different month is not a
      // selection in the grid the visitor is looking at.
      return pickedDay && !pickedDay.startsWith(monthPrefix) ? null : pickedDay;
    }
    const dayKeys = new Set(inMonth.map(ms => dayKeyInZone(ms, timezone)));
    if (pickedDay && dayKeys.has(pickedDay)) return pickedDay;
    return dayKeyInZone(inMonth[0], timezone);
  }, [step, timezone, slots, pickedDay, monthOffset]);

  // Fully-booked month with more ahead → auto-advance (bounded, ≤3 hops)
  // before showing the empty state.
  useEffect(() => {
    if (
      step === 'slot' &&
      availability &&
      !isFetchingAvailability &&
      durationMs != null &&
      slots.length === 0 &&
      availability.hasMore &&
      autoAdvanceCount.current < 3 &&
      // Not while a chip's POST is in flight — paging would unmount it.
      !postInFlight()
    ) {
      autoAdvanceCount.current += 1;
      setMonthOffset(monthOffset + 1);
    }
  }, [step, availability, isFetchingAvailability, durationMs, slots, monthOffset, setMonthOffset, postInFlight]);

  /** The back edge's destination from the form: the calendar, with any
   *  submit error cleared so the visitor doesn't carry it back. */
  const backToSlot = useCallback(() => {
    setStep('slot');
    setBookingError(null);
  }, []);

  /** details-first's inverse: back from the CALENDAR to the form. The stash is
   *  what repopulates it, so nothing is cleared here but the error. */
  const backToDetails = useCallback(() => {
    // Not while a slot's POST is in flight — the step must stay on the
    // calendar the spinner lives on until the result routes it.
    if (postInFlight()) return;
    // No slot rides back to the form: in this flow the form never legitimately
    // holds one (the slot IS the submit), and a chip the server rejected with a
    // slot-step toast would otherwise print in the form's summary line.
    setSelectedSlot(null);
    setStep('details');
    setBookingError(null);
  }, [postInFlight]);

  /**
   * details-first: Continue does not POST. It validates, freezes the answers
   * and the humanity signals (captured HERE, while the form and its honeypot
   * are still mounted — `getSignals()` reads a detached ref once they unmount),
   * and hands over to the calendar.
   */
  const stashDetails = useCallback(
    (payload: Record<string, unknown>): Promise<void> => {
      setBookingError(null);
      setStash({ payload, signals: getSignals() });
      setStep('slot');
      // The visitor has been filling a form; the month they are about to see
      // may have moved on, and its hop budget should start fresh.
      autoAdvanceCount.current = 0;
      void refetchAvailability();
      // Deliberately NOT `async`: nothing here is awaited. The refetch is
      // fire-and-forget so the calendar paints from cache the moment the step
      // flips, and awaiting it would hold `BookingForm`'s isSubmitting past
      // the unmount. `onSubmit` is Promise-returning, hence the explicit
      // resolve rather than an empty async body (which `require-await` flags).
      return Promise.resolve();
    },
    [getSignals, refetchAvailability],
  );

  const handleSubmit = useCallback(
    async (payload: Record<string, unknown>) => {
      // Captured BEFORE the clear below: `book()` reports a re-entrant call as
      // a VALIDATION code carrying `BOOKING_IN_FLIGHT_MESSAGE`, and by
      // then this clear has already run — so a double-click would wipe a
      // visible SLOT_TAKEN alert on its way to being ignored.
      const priorError = bookingError;
      setBookingError(null);
      const result = await book(payload);

      // Not an error: the hook's in-flight guard. No toast, no step change.
      if (!result.ok && result.message === BOOKING_IN_FLIGHT_MESSAGE) {
        setBookingError(priorError);
        return;
      }
      if (result.ok && result.confirmation) {
        // The details form may have unmounted (details-first); its attempt id rides the payload.
        completeFormRescue(rescue, payload[FORM_RESCUE_ATTEMPT_FIELD]);
        setConfirmation(result.confirmation);
        setStep('confirmed');
        onBooked?.(result.confirmation);
        return;
      }
      const code = result.code ?? 'TEMPORARILY_UNAVAILABLE';
      setBookingError(code);
      if (code === 'SLOT_TAKEN') {
        // Recover: refresh the grid (the slot vanishes) and reset the timing
        // signal so the retry isn't flagged too-fast.
        setSelectedSlot(null);
        setStep('slot');
        // NOT in details-first: the retry re-POSTs the frozen stash, so
        // `getSignals()` is never consulted again — but `resetSignals()` also
        // re-stamps `startedAtRef`, which would make a LATER Continue (after a
        // VALIDATION round-trip) read as too-fast against the min-fill floor.
        if (!detailsFirst) resetSignals();
        void refetchAvailability();
      } else {
        // details-first: the chip that submitted is un-picked on EVERY failure —
        // selection means submit in this flow, so a rejected chip must not sit
        // in the selected variant (and the form's summary must never show a
        // slot the server did not accept).
        if (detailsFirst) setSelectedSlot(null);
        if (detailsFirst && (code === 'VALIDATION' || code === 'INVALID_EMAIL')) {
          // DETAILS errors: the form is unmounted by now, so send the visitor
          // back to it (the stash repopulates every answer).
          setStep('details');
        }
        // The error surface is the TOAST, full stop (host-mounted Toaster —
        // every hub platform mounts it globally; embedders must too). A silent
        // return to an unchanged form would read as nothing having happened.
        toast({
          variant: 'error',
          title: 'Booking failed',
          description: BOOKING_ERROR_COPY[code] ?? BOOKING_ERROR_COPY.VALIDATION,
        });
      }
    },
    [book, bookingError, detailsFirst, onBooked, refetchAvailability, rescue, resetSignals, toast],
  );

  const escapeHatch = fallbackUrl ? (
    <Button variant="outline" size="small-legacy" href={fallbackUrl} openInNewTab>
      Open in HubSpot
    </Button>
  ) : null;

  // ---- terminal / degraded states -----------------------------------------

  /** The card's ONE back edge, per flow and step — the skeleton and the loaded
   *  panel wire the same one, so a month load can never swap it for the host's
   *  exit under a details-first visitor. */
  const backEdge = detailsFirst ? (step === 'slot' ? backToDetails : onBack) : step === 'details' ? backToSlot : onBack;

  // The card states ONE height and everything inside derives from it (`schedulerCardClasses`).
  const { cardClass, innerClass, actionPanelClass, stepPanelClass } = schedulerCardClasses(flow, step, className);

  /** One card SHAPE for every degraded return below. */
  const degraded = (message: string) => (
    <SchedulerDegradedCard flow={flow} className={className} message={message} action={escapeHatch} />
  );
  const degradedCard = degraded("We couldn't load available call times. Please try again shortly.");

  if (!coldStart) {
    if (availabilityError || !availability) return degradedCard;
    if (!isNativelyBookable(availability)) {
      // Fail closed — never render a half-working native form on a link with
      // questions or consent we can't faithfully reproduce.
      return degraded('This meeting type is booked directly on HubSpot.');
    }
  }

  // ---- the card ------------------------------------------------------------

  if (modal) {
    // slot-first only, so the form's Back is the calendar and the calendar's is the host's exit.
    const modalBack = step === 'details' ? backToSlot : onBack;
    const onSelectDuration = (ms: number) => {
      setDurationMs(ms);
      setSelectedDay(null);
      setSelectedSlot(null);
    };
    const summary =
      selectedSlot != null && durationMs != null && timezone != null
        ? `${formatDateWithTimezone(selectedSlot, timezone, 'weekdayDateTimeZoned', { viewerLocale: true })} · ${formatDurationCompact(durationMs / 1000)}`
        : null;
    return (
      <div className={cn(MODAL_STACK_CLASS, className)}>
        {/* One tree loading and loaded: the region announces only on a cold start, so the first read never remounts the card. */}
        <LoadingRegion label="Loading available times" announce={coldStart} className={MODAL_CARD_CLASS}>
          {/* The window's one back edge: on the form it returns to the
              calendar at every width; on the calendar it is the host's exit,
              drawn on a phone only - the window has an X everywhere else. */}
          {modalBack && (
            <StepBackButton
              onClick={modalBack}
              className={cn(
                'px-[var(--spacing-system-m)] pt-[var(--spacing-system-m)]',
                step === 'slot' && 'content-md:hidden',
              )}
            />
          )}
          <SchedulerModalHeader
            loading={coldStart}
            hosts={shownHosts}
            durationsMs={durations}
            selectedDurationMs={durationMs}
            onSelectDuration={onSelectDuration}
            timezone={timezone}
            onTimezoneChange={setTimezone}
            locked={step !== 'slot'}
            // The zone is chosen with the time; the form restates it in its
            // summary line, so the picker is the calendar's only.
            showTimezone={step === 'slot'}
          />
          {step === 'confirmed' && confirmation && timezone ? (
            <div className={MODAL_STEP_CLASS}>
              <Confirmation confirmation={confirmation} timezone={timezone} />
            </div>
          ) : step === 'details' && durationMs != null && selectedSlot != null && timezone ? (
            <div className={cn(MODAL_STEP_CLASS, 'gap-[var(--spacing-system-m)]')}>
              {summary && <p className="text-ods-text-primary text-h4">{summary}</p>}
              <DetailsForm
                fieldRows={MODAL_FIELD_ROWS}
                {...detailsFormProps}
                availability={availability}
                meetingId={meetingId}
                startTimeMs={selectedSlot}
                durationMs={durationMs}
                timezone={timezone}
                formId={modalFormId}
                hideSubmit
                onValidityChange={setModalFormValid}
                isSubmitting={isSubmitting}
                onSubmit={handleSubmit}
                honeypotInputProps={honeypotInputProps}
                getSignals={getSignals}
                rescue={rescue}
              />
            </div>
          ) : (
            <>
              {bookingError === 'SLOT_TAKEN' && (
                <Alert variant="warning" className="mx-[var(--spacing-system-m)] mt-[var(--spacing-system-m)] w-auto">
                  <AlertDescription>
                    That time was just taken — pick another slot below. (If you already submitted, check your email for
                    a confirmation before rebooking.)
                  </AlertDescription>
                </Alert>
              )}
              {!coldStart && (!timezone || durationMs == null) && durations.length === 0 && !isFetchingAvailability ? (
                <div className={cn(MODAL_STEP_CLASS, 'items-start gap-[var(--spacing-system-m)]')}>
                  <p className="text-ods-text-secondary text-h6">No call times are published right now.</p>
                  {escapeHatch}
                </div>
              ) : (
                // On a cold start, or waiting for the zone or the length, the picker draws its own skeleton (`loading`).
                <SlotPicker
                  loading={coldStart || !timezone || durationMs == null}
                  layout="modal"
                  slots={slots}
                  timezone={timezone}
                  monthOffset={monthOffset}
                  onMonthOffsetChange={o => {
                    setSelectedDay(null);
                    setSelectedSlot(null);
                    setMonthOffset(o);
                  }}
                  selectedSlot={selectedSlot}
                  onSelectSlot={setSelectedSlot}
                  selectedDay={selectedDay}
                  onSelectDay={setSelectedDay}
                  isLoading={isLoadingAvailability}
                />
              )}
            </>
          )}
        </LoadingRegion>
        {step === 'slot' && (
          <ModalFooter
            onCancel={onBack}
            primary={
              <Button
                disabled={selectedSlot == null || durationMs == null}
                onClick={() => setStep('details')}
                className={MODAL_PRIMARY_CLASS}
              >
                Continue
              </Button>
            }
          />
        )}
        {step === 'details' && (
          <ModalFooter
            onCancel={onBack}
            primary={
              <Button
                type="submit"
                form={modalFormId}
                loading={isSubmitting}
                disabled={isSubmitting || !modalFormValid}
                className={MODAL_PRIMARY_CLASS}
              >
                {preset.submitLabel}
              </Button>
            }
          />
        )}
      </div>
    );
  }

  return (
    <div className={cardClass}>
      {/* One tree loading and loaded: the region announces only on a cold start. */}
      <LoadingRegion label="Loading available times" announce={coldStart} className={innerClass}>
        {!formOnly && (
          <SchedulerContextPanel
            loading={coldStart}
            hosts={shownHosts}
            title={title}
            description={description}
            durationsMs={durations}
            selectedDurationMs={durationMs}
            onSelectDuration={ms => {
              setDurationMs(ms);
              setSelectedDay(null);
              setSelectedSlot(null);
              // slot-first only. In details-first `details` is step ONE, so this
              // would yank a mid-typing visitor onto the calendar and unmount the
              // form under them.
              if (!detailsFirst && step === 'details') setStep('slot');
            }}
            timezone={timezone}
            onTimezoneChange={setTimezone}
            // ONE back edge for the whole card, in the panel that never swaps.
            // Its destination is simply "the previous step": from the form back
            // to the calendar, from the calendar out of the scheduler (if the
            // host gave us an exit at all). Two Backs on screen reading the same
            // word with different destinations was the ambiguity the details
            // step used to carry.
            // details-first inverts the mapping: Back at `slot` returns to the
            // form. At `details` the form-only layout mounts no panel, so a host
            // exit is not rendered there (the page around the card is the exit).
            onBack={backEdge}
            // `locked` HIDES the selectors (post-selection steps); `disabled`
            // keeps them mounted but inert. details-first needs the second while
            // a POST is in flight: a mid-flight change would clear the slot
            // under the spinner while the body already built carries the old
            // duration — and unmounting the row would shift the grid under it.
            locked={detailsFirst ? step === 'confirmed' : step !== 'slot'}
            disabled={detailsFirst && isSubmitting}
            // The zone still governs every time on screen — including the
            // summary line on the form — so the picker stays until there is
            // nothing left to re-read in it.
            showTimezone={step !== 'confirmed'}
            className={CONTEXT_PANEL_CLASS}
          />
        )}

        {/* Scrolls INSIDE the fixed card rather than growing it — see
            MEETING_SCHEDULER_H. `min-h-0` is what lets it: a flex item's
            default `min-height:auto` refuses to shrink below its content. */}
        <div className={actionPanelClass}>
          {coldStart ? (
            // The month is not here yet: the step's own part draws its skeleton in the loaded wrapper. Both terms
            // matter: without `formOnly` this would be a calendar where the form belongs; paging a month AFTER
            // Continue (at `step === 'slot'`) keeps the calendar.
            formOnly ? (
              <div className={stepPanelClass}>
                <DetailsForm
                  loading
                  {...detailsFormProps}
                  availability={availability}
                  meetingId={meetingId}
                  timezone={timezone}
                  deferSlot={detailsFirst}
                  submitLabel={preset.submitLabel}
                  footerNote={preset.footerNote}
                  isSubmitting={false}
                  onSubmit={NOOP_SUBMIT}
                  honeypotInputProps={honeypotInputProps}
                  getSignals={getSignals}
                />
              </div>
            ) : (
              <div className="flex flex-col gap-[var(--spacing-system-m)] content-md:min-h-0 content-md:flex-1">
                <SlotPicker
                  loading
                  slots={slots}
                  timezone={timezone}
                  monthOffset={monthOffset}
                  onMonthOffsetChange={LOADING_NOOP}
                  selectedSlot={null}
                  onSelectSlot={LOADING_NOOP}
                  selectedDay={null}
                  onSelectDay={LOADING_NOOP}
                />
              </div>
            )
          ) : step === 'confirmed' && confirmation && timezone ? (
            <div className={stepPanelClass}>
              <Confirmation confirmation={confirmation} timezone={timezone} />
            </div>
          ) : step === 'details' &&
            (detailsFirst
              ? // The form is step ONE here: no slot yet, and `timezone` is null
                // on the server render, so neither may gate the PANEL. A link
                // publishing no durations has no form worth showing; it gets the
                // "nothing published" message below at every moment, refetch or
                // not — never a calendar skeleton in the form-only layout.
                durations.length > 0
              : durationMs != null && selectedSlot != null && timezone) ? (
            <div className={cn(stepPanelClass, 'gap-[var(--spacing-system-m)]')}>
              {/* Top-aligned, and no back edge of its own: the ONE back edge
                  lives in the context panel at every step (the `onBack` wired on `SchedulerContextPanel`),
                  which is where the design puts it and the only spot that
                  stays put while this side swaps between calendar and form.

                  The summary keeps its OWN guard — including `timezone`, which
                  is null pre-hydration and which `Intl.DateTimeFormat` throws a
                  RangeError on rather than ignoring. */}
              {selectedSlot != null && durationMs != null && timezone != null && (
                <p className="text-ods-text-primary text-h4">
                  {formatDateWithTimezone(selectedSlot, timezone, 'weekdayDateTimeZoned', { viewerLocale: true })} ·{' '}
                  {formatDurationCompact(durationMs / 1000)}
                </p>
              )}
              <DetailsForm
                {...detailsFormProps}
                availability={availability}
                meetingId={meetingId}
                startTimeMs={selectedSlot ?? undefined}
                durationMs={durationMs ?? undefined}
                timezone={timezone}
                deferSlot={detailsFirst}
                submitLabel={preset.submitLabel}
                footerNote={preset.footerNote}
                initialValues={detailsFirst ? stash?.payload : undefined}
                isSubmitting={isSubmitting}
                onSubmit={detailsFirst ? stashDetails : handleSubmit}
                honeypotInputProps={honeypotInputProps}
                getSignals={getSignals}
                rescue={rescue}
              />
            </div>
          ) : (
            <div className="flex flex-col gap-[var(--spacing-system-m)] content-md:min-h-0 content-md:flex-1">
              {bookingError === 'SLOT_TAKEN' && (
                <Alert
                  variant="warning"
                  className="mx-[var(--spacing-system-l)] mt-[var(--spacing-system-l)] w-auto content-lg:m-0 content-lg:w-full"
                >
                  <AlertDescription>
                    That time was just taken — pick another slot below. (If you already submitted, check your email for
                    a confirmation before rebooking.)
                  </AlertDescription>
                </Alert>
              )}
              {(!timezone || durationMs == null) && durations.length === 0 && (!isFetchingAvailability || formOnly) ? (
                // The LINK publishes nothing at all — a different thing from a
                // fully-booked month, and the only case the escape hatch is
                // the right answer to. In the form-only layout it holds through
                // a refetch too: the alternative frame is a calendar skeleton
                // where a form belongs.
                <div className="flex flex-col items-start gap-[var(--spacing-system-m)]">
                  <p className="text-ods-text-secondary text-h6">No call times are published right now.</p>
                  {escapeHatch}
                </div>
              ) : (
                // The picker owns the loading and the empty month — it keeps
                // the calendar up either way, so there is no branch here that
                // can take it off screen mid-flow. In the pre-mount
                // timezone-resolution window (every SSR load hits it for one
                // frame-batch) it draws its own skeleton (`loading`).
                <SlotPicker
                  loading={!timezone || durationMs == null}
                  slots={slots}
                  timezone={timezone}
                  monthOffset={monthOffset}
                  onMonthOffsetChange={o => {
                    // details-first: a POST is in flight from this grid; paging
                    // would clear the spinning chip and swap the key under it.
                    if (postInFlight()) return;
                    setSelectedDay(null);
                    setSelectedSlot(null);
                    setMonthOffset(o);
                  }}
                  selectedSlot={selectedSlot}
                  onSelectSlot={ms => {
                    if (!detailsFirst) {
                      setSelectedSlot(ms);
                      // The modal's Continue is what moves on; the card moves at the click.
                      if (!modal) setStep('details');
                      return;
                    }
                    // details-first: the slot IS the submit. The step stays
                    // 'slot' for the whole POST — moving it here would unmount
                    // the chip the spinner lives on and fight the SLOT_TAKEN
                    // branch, which puts the visitor back on this calendar.
                    // `isSubmitting` is the render's snapshot; a second chip
                    // clicked in the same frame sees it false. The ref is the
                    // synchronous lock, so the second click changes nothing.
                    if (postInFlight() || !stash) return;
                    inFlightRef.current = true;
                    setSelectedSlot(ms);
                    void handleSubmit({
                      ...stash.payload,
                      ...stash.signals,
                      meetingId,
                      // `ms`, NOT `selectedSlot` — the setState above has not
                      // committed inside this handler, so state holds null on
                      // the first booking and the PREVIOUS slot on a retry.
                      startTimeMs: ms,
                      // Live values: both stay editable after Continue, so the
                      // copies frozen at that point can be stale.
                      durationMs,
                      timezone,
                      // Live too: the page's context can change while the visitor is on the calendar.
                      ...bookingContextFields(detailsFormProps?.context),
                    }).finally(() => {
                      inFlightRef.current = false;
                    });
                  }}
                  selectedDay={selectedDay}
                  onSelectDay={day => {
                    // Same lock: another day would swap the times column out
                    // from under the spinning chip.
                    if (postInFlight()) return;
                    setSelectedDay(day);
                  }}
                  isLoading={isLoadingAvailability}
                  // Distinct from `isLoading`, which swaps the whole times
                  // column for a skeleton: the grid must stay up with the
                  // clicked chip spinning.
                  isSubmitting={detailsFirst ? isSubmitting : undefined}
                />
              )}
            </div>
          )}
        </div>
      </LoadingRegion>
    </div>
  );
}

export interface MeetingSchedulerModalProps {
  isOpen: boolean;
  onClose: () => void;
  /** The window's heading, e.g. "Book an Onboarding Call". */
  title: string;
  /** The link to book (from the host's `/api/meetings` directory); `null` while it is read or when there is none. */
  link: SchedulingLink | null;
  /** The host is still reading `link`: the scheduler draws its own loading state in its place. */
  loading?: boolean;
  /** Endpoints prefix, as on `HubSpotMeetingScheduler`. */
  apiBaseUrl?: string;
  /** Fires after a confirmed booking, once the booked toast is up; the window closes itself. */
  onBooked?: (booking: BookingConfirmation) => void;
  /** The line shown in place of the scheduler when there is no link to book. */
  emptyMessage?: string;
  className?: string;
}

/**
 * The whole booking window: a 600px `ModalV2` with the title, the scheduler in
 * its modal layout, and a booked toast. The window closes on a confirmed
 * booking, and on a phone's Cancel (the scheduler's host exit).
 *
 * The host passes the link it resolved, not a meeting id: the same read
 * usually decides whether the entry point is offered at all, so the window
 * takes its answer rather than reading the directory again. While it is read
 * the scheduler draws its loading state in the same tree, so nothing remounts
 * when the link lands.
 */
export function MeetingSchedulerModal({
  isOpen,
  onClose,
  title,
  link,
  loading = false,
  apiBaseUrl = '',
  onBooked,
  emptyMessage = 'No calls can be booked right now.',
  className,
}: MeetingSchedulerModalProps) {
  const { toast } = useToast();

  return (
    <ModalV2 isOpen={isOpen} onClose={onClose} className={cn('md:max-w-[600px]', className)}>
      <ModalV2Header>
        <ModalV2Title>{title}</ModalV2Title>
      </ModalV2Header>
      {/* The window scrolls as a whole on a phone (the scheduler's footer rides
          with the card); without this slot the body has no scroll box at all. */}
      <ModalV2Content className="flex flex-col">
        {link || loading ? (
          <LoadingWhen loading={!link}>
            <HubSpotMeetingScheduler
              layout="modal"
              meetingId={link?.id ?? ''}
              apiBaseUrl={apiBaseUrl}
              hosts={link?.hosts}
              fallbackUrl={link?.link}
              onBack={onClose}
              onBooked={booking => {
                const when = formatDateWithTimezone(booking.startTimeMs, VIEWER_TIMEZONE, 'weekdayDateTimeZoned', {
                  viewerLocale: true,
                });
                toast({
                  title: 'Call booked',
                  description: `${booking.title} - ${when}. Check your email for the invite.`,
                  variant: 'success',
                });
                onBooked?.(booking);
                onClose();
              }}
            />
          </LoadingWhen>
        ) : (
          <p className="text-ods-text-secondary text-h4">{emptyMessage}</p>
        )}
      </ModalV2Content>
    </ModalV2>
  );
}

// The override surface: a host builds its `detailsForm` by re-rendering
// `BookingForm` with `fieldRows`, so it needs both from this entry point (the
// package exports `./components/meeting-scheduler`, not the file beneath it).
export {
  BookingForm,
  formFieldOptionLabel,
  type BookingFormProps,
  type BookingFieldRow,
  type BookingFieldSlot,
  type BookingFieldCopy,
  type BookingFormConsent,
} from './booking-form';

export { BookingContextSummary } from './booking-context-summary';

export {
  MeetingSchedulerDirectory,
  MEETING_DIRECTORY_PAGE_SIZE,
  type MeetingSchedulerDirectoryProps,
} from './directory';
export type { MeetingAvailability, BookingConfirmation, MeetingBookingErrorCode, MeetingHost };
export type {
  SchedulingLink,
  SchedulingLinksPayload,
  DeniedEmailDomains,
  BookingContext,
  BookingContextSlot,
} from '../../schemas/meeting-booking-schema';
