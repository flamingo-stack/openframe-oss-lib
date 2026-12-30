import type { Meta, StoryObj } from '@storybook/nextjs-vite';
import { useRef, useState } from 'react';
import { Button } from '../components/ui/button';
import { ChipTextarea, type ChipTextareaRef, type TextChip } from '../components/ui/chip-textarea';

const CHIPS: readonly TextChip[] = [
  { token: 'device', label: 'device' },
  { token: 'customer', label: 'customer' },
];
const write = (token: string) => `{${token}}`;
const parse = (text: string) =>
  text
    .split(/(\{\w+\})/)
    .filter(Boolean)
    .map(part => CHIPS.find(chip => write(chip.token) === part) ?? part);

function Example() {
  const box = useRef<ChipTextareaRef>(null);
  const [value, setValue] = useState('Free up disk space on {device}.');
  return (
    <div className="flex max-w-xl flex-col gap-[var(--spacing-system-xsf)]">
      <ChipTextarea
        ref={box}
        label="Request"
        aria-label="Request"
        rows={3}
        value={value}
        onChange={setValue}
        parse={parse}
        write={write}
      />
      <div className="flex gap-[var(--spacing-system-xsf)]">
        {CHIPS.map(chip => (
          <Button key={chip.token} variant="outline" onClick={() => box.current?.insert(chip)}>
            {chip.label}
          </Button>
        ))}
      </div>
    </div>
  );
}

const meta = { title: 'UI/ChipTextarea', component: Example } satisfies Meta<typeof Example>;
export default meta;
export const Default: StoryObj<typeof meta> = {};
