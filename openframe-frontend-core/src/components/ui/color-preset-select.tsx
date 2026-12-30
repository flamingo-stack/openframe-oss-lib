'use client';

import { useState } from 'react';
import { HexColorPicker } from 'react-colorful';
import { cn } from '../../utils/cn';
import { HEX_PATTERN, hexToRgb, hslToRgb, rgbToHex, rgbToHsl } from '../../utils/ods-color-utils';
import { Chevron02DownIcon } from '../icons-v2-generated/arrows/chevron-02-down-icon';
import { Popover, PopoverContent, PopoverTrigger } from '../popover';
import { ActionsMenuDropdown, type ActionsMenuGroup } from './actions-menu';
import { ColorSwatch } from './color-swatch';
import { Input } from './input';
import { InputTrigger } from './input-trigger';
import { LoadingWhen, useLoadingScope } from './loading-scope';

export interface ColorPreset {
  key: string;
  label: string;
  color: string;
}

// Ticket-status palette.
export const TICKET_STATUS_COLOR_PRESETS: readonly ColorPreset[] = [
  { key: 'green', label: 'Green', color: '#5ea62e' },
  { key: 'lime', label: 'Lime', color: '#8bc34a' },
  { key: 'teal', label: 'Teal', color: '#4db6ac' },
  { key: 'sky', label: 'Sky', color: '#4fc3f7' },
  { key: 'periwinkle', label: 'Periwinkle', color: '#7e9cd8' },
  { key: 'lavender', label: 'Lavender', color: '#b39ddb' },
  { key: 'yellow', label: 'Yellow', color: '#e1b32f' },
  { key: 'sand', label: 'Sand', color: '#f0c674' },
  { key: 'peach', label: 'Peach', color: '#f39c7a' },
  { key: 'red', label: 'Red', color: '#f36666' },
  { key: 'pink', label: 'Pink', color: '#e988a8' },
  { key: 'neutral', label: 'Neutral', color: '#b0b0b0' },
];

export const CUSTOM_PRESET_KEY = 'custom';
export const DEFAULT_CUSTOM_STATUS_COLOR = '#888888';

function TriggerChevron() {
  return (
    <Chevron02DownIcon size={24} className="transition-transform duration-200 group-data-[state=open]:rotate-180" />
  );
}

export interface ColorPresetSelectProps {
  value: string;
  presetKey?: string;
  onChange: (next: { color: string; preset?: string }) => void;
  presets?: readonly ColorPreset[];
  disabled?: boolean;
  className?: string;
}

export function ColorPresetSelect({
  value,
  presetKey,
  onChange,
  presets = TICKET_STATUS_COLOR_PRESETS,
  disabled,
  className,
}: ColorPresetSelectProps) {
  const selectedPreset = presets.find(p => p.key === presetKey);
  const isCustom = !selectedPreset;
  const displayLabel = selectedPreset?.label ?? 'Custom';
  const displayColor = selectedPreset?.color ?? value;

  const groups: ActionsMenuGroup[] = [
    {
      items: [
        ...presets.map(p => ({
          id: p.key,
          label: p.label,
          icon: <ColorSwatch color={p.color} />,
          onClick: () => onChange({ color: p.color, preset: p.key }),
        })),
        {
          id: CUSTOM_PRESET_KEY,
          label: 'Custom',
          icon: <ColorSwatch color={isCustom ? value : DEFAULT_CUSTOM_STATUS_COLOR} />,
          onClick: () => onChange({ color: value, preset: undefined }),
        },
      ],
    },
  ];

  return (
    <ActionsMenuDropdown
      groups={groups}
      align="start"
      sideOffset={4}
      customTrigger={
        <InputTrigger
          disabled={disabled}
          aria-label={`Color: ${displayLabel}`}
          startIcon={<ColorSwatch color={displayColor} />}
          selectedLabel={displayLabel}
          endIcon={<TriggerChevron />}
          className={cn('group', className)}
        />
      }
    />
  );
}

// ---------------------------------------------------------------------------
// ColorPickerInput — saturation/value + hue + HEX/RGB/HSL inputs
// Public contract: `value` and `onChange` are always hex (#rrggbb).
// Conversion helpers live in `utils/ods-color-utils`.
// ---------------------------------------------------------------------------

const FORMATS = ['HEX', 'RGB', 'HSL'] as const;
type ColorFormat = (typeof FORMATS)[number];

// Channel inputs are number-shaped and centered; HEX is text-shaped and left-aligned.
// Both target the Input component's inner <input> via the descendant selector.
// `flex-1 min-w-0` lets each input share the row width and shrink below content;
// without it, Input's `w-full` outer makes siblings overflow the popover.
const channelInputClass = 'flex-1 min-w-0 [&_input]:text-center [&_input]:tabular-nums';
const hexInputClass = 'flex-1 min-w-0 [&_input]:uppercase';

function HexInputs({ value, onChange }: { value: string; onChange: (hex: string) => void }) {
  // Adopt an externally-changed colour (the picker's canvas / hue slider drive
  // this input too). Adjusted while rendering — React's documented prop-sync
  // pattern — not from an effect: the input's `value` IS `draft`, so an effect
  // painted one frame of the previous hex while dragging the canvas.
  const [draft, setDraft] = useState(value);
  const [syncedValue, setSyncedValue] = useState(value);
  if (syncedValue !== value) {
    setSyncedValue(value);
    setDraft(value);
  }

  const commit = () => {
    const candidate = (draft.startsWith('#') ? draft : `#${draft}`).toLowerCase();
    if (HEX_PATTERN.test(candidate) && candidate !== value.toLowerCase()) onChange(candidate);
    else setDraft(value);
  };

  return (
    <Input
      type="text"
      value={draft}
      onChange={e => setDraft(e.target.value)}
      onBlur={commit}
      onKeyDown={e => {
        if (e.key === 'Enter') {
          e.preventDefault();
          commit();
        }
      }}
      spellCheck={false}
      aria-label="Hex color value"
      className={hexInputClass}
    />
  );
}

function ChannelInput({
  value,
  min,
  max,
  ariaLabel,
  onCommit,
}: {
  value: number;
  min: number;
  max: number;
  ariaLabel: string;
  onCommit: (next: number) => void;
}) {
  // Same prop-sync as HexInputs above, and for the same reason.
  const [draft, setDraft] = useState(String(value));
  const [syncedValue, setSyncedValue] = useState(value);
  if (syncedValue !== value) {
    setSyncedValue(value);
    setDraft(String(value));
  }

  const commit = () => {
    const parsed = Number.parseInt(draft, 10);
    const next = Number.isFinite(parsed) ? Math.max(min, Math.min(max, parsed)) : value;
    // Every blur lands here, typed or not. The channels are rounded, so a hex rebuilt from an unchanged one can be a
    // different colour: only a new number is committed. The draft always goes back to the colour's own number, and the
    // prop-sync brings in the new one: a grey keeps hue 0, so a hue typed on it would wait here for the next blur.
    setDraft(String(value));
    if (next !== value) onCommit(next);
  };

  return (
    <Input
      type="text"
      inputMode="numeric"
      pattern="[0-9]*"
      value={draft}
      onChange={e => setDraft(e.target.value.replace(/[^0-9]/g, ''))}
      onBlur={commit}
      onKeyDown={e => {
        if (e.key === 'Enter') {
          e.preventDefault();
          commit();
        }
      }}
      aria-label={ariaLabel}
      className={channelInputClass}
    />
  );
}

function RgbInputs({ value, onChange }: { value: string; onChange: (hex: string) => void }) {
  const rgb = hexToRgb(value) ?? { r: 0, g: 0, b: 0 };
  const update = (next: { r?: number; g?: number; b?: number }) => {
    const r = next.r ?? rgb.r;
    const g = next.g ?? rgb.g;
    const b = next.b ?? rgb.b;
    onChange(rgbToHex(r, g, b));
  };
  return (
    <>
      <ChannelInput value={rgb.r} min={0} max={255} ariaLabel="Red" onCommit={r => update({ r })} />
      <ChannelInput value={rgb.g} min={0} max={255} ariaLabel="Green" onCommit={g => update({ g })} />
      <ChannelInput value={rgb.b} min={0} max={255} ariaLabel="Blue" onCommit={b => update({ b })} />
    </>
  );
}

function HslInputs({ value, onChange }: { value: string; onChange: (hex: string) => void }) {
  const rgb = hexToRgb(value) ?? { r: 0, g: 0, b: 0 };
  const hsl = rgbToHsl(rgb.r, rgb.g, rgb.b);
  const update = (next: { h?: number; s?: number; l?: number }) => {
    const h = next.h ?? hsl.h;
    const s = next.s ?? hsl.s;
    const l = next.l ?? hsl.l;
    const out = hslToRgb(h, s, l);
    onChange(rgbToHex(out.r, out.g, out.b));
  };
  return (
    <>
      <ChannelInput value={hsl.h} min={0} max={360} ariaLabel="Hue" onCommit={h => update({ h })} />
      <ChannelInput value={hsl.s} min={0} max={100} ariaLabel="Saturation" onCommit={s => update({ s })} />
      <ChannelInput value={hsl.l} min={0} max={100} ariaLabel="Lightness" onCommit={l => update({ l })} />
    </>
  );
}

export interface ColorPickerInputProps {
  value: string;
  onChange: (color: string) => void;
  disabled?: boolean;
  className?: string;
  /** The color is still being read: the field draws its box with a bar for the value and cannot open. A loading
   *  scope does the same. */
  loading?: boolean;
}

export function ColorPickerInput({
  value,
  onChange,
  disabled,
  className,
  loading: loadingProp,
}: ColorPickerInputProps) {
  // ONE switch: in a page's loading state (or while the host reads the color) the field is its loading form.
  const loading = useLoadingScope() || !!loadingProp;
  const [open, setOpen] = useState(false);
  const [format, setFormat] = useState<ColorFormat>('HEX');

  const formatGroups: ActionsMenuGroup[] = [
    {
      items: FORMATS.map(f => ({
        id: f,
        label: f,
        onClick: () => setFormat(f),
      })),
    },
  ];

  const trigger = (
    <InputTrigger
      disabled={disabled}
      aria-label="Pick custom color"
      startIcon={<ColorSwatch color={value} />}
      selectedLabel={<span className="uppercase">{value}</span>}
      endIcon={<TriggerChevron />}
      className={cn('group', className)}
    />
  );

  if (loading) {
    // The field's own box, inert: its swatch and its value draw their loading forms in the scope.
    return (
      <span inert aria-hidden className="contents">
        <LoadingWhen loading>{trigger}</LoadingWhen>
      </span>
    );
  }

  return (
    <Popover open={open} onOpenChange={setOpen}>
      <PopoverTrigger asChild>{trigger}</PopoverTrigger>
      <PopoverContent
        align="start"
        sideOffset={4}
        className="z-[1400] w-[320px] rounded-md border border-ods-border bg-ods-card p-[var(--spacing-system-sf)] text-ods-text-primary shadow-md [&_.react-colorful\\_\\_hue]:!mt-[var(--spacing-system-m)] [&_.react-colorful\\_\\_hue]:!h-4 [&_.react-colorful\\_\\_last-control]:!rounded-lg [&_.react-colorful\\_\\_saturation]:!rounded-sm [&_.react-colorful]:!h-[190px] [&_.react-colorful]:!w-full"
      >
        <div className="flex flex-col gap-[var(--spacing-system-m)]">
          <HexColorPicker color={value} onChange={onChange} />
          <div className="flex items-center gap-[var(--spacing-system-xs)]">
            <ActionsMenuDropdown
              groups={formatGroups}
              align="start"
              sideOffset={4}
              contentClassName="z-[1500]"
              customTrigger={
                <InputTrigger
                  aria-label={`Color format: ${format}`}
                  selectedLabel={format}
                  endIcon={<TriggerChevron />}
                  className="group w-24 shrink-0"
                />
              }
            />
            <div className="flex min-w-0 flex-1 items-center gap-[var(--spacing-system-xs)]">
              {format === 'HEX' && <HexInputs value={value} onChange={onChange} />}
              {format === 'RGB' && <RgbInputs value={value} onChange={onChange} />}
              {format === 'HSL' && <HslInputs value={value} onChange={onChange} />}
            </div>
          </div>
        </div>
      </PopoverContent>
    </Popover>
  );
}
