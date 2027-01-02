'use client';

import DatePicker from 'react-datepicker';
import { cn } from '../utils/cn';
import { Label } from './ui/label';

interface DateTimePickerProps {
  value?: Date;
  onChange: (date: Date | null) => void;
  disabled?: boolean;
  label?: string;
  placeholder?: string;
  className?: string;
  showTimeSelect?: boolean;
  timeFormat?: string;
  timeIntervals?: number;
  dateFormat?: string;
}

// Shared input styling that matches Input component pattern
const inputClassName = cn(
  'flex h-10 w-full rounded-md border px-3 py-2 text-sm ring-offset-background',
  'file:border-0 file:bg-transparent file:text-sm file:font-medium',
  'focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-offset-2',
  'touch-manipulation disabled:cursor-not-allowed disabled:opacity-50',
  // Admin theme colors
  'border-ods-border bg-ods-card text-ods-text-primary',
  'placeholder:text-ods-text-muted focus-visible:ring-ods-accent',
  'text-base md:text-sm', // Mobile zoom prevention
);

export function DateTimePicker({
  value,
  onChange,
  disabled = false,
  label,
  placeholder = 'Select date and time',
  className,
  showTimeSelect = true,
  timeFormat = 'HH:mm',
  timeIntervals = 15,
  dateFormat = 'MMMM d, yyyy h:mm aa',
}: DateTimePickerProps) {
  return (
    <div className={cn('space-y-2', className)}>
      {label && <Label className="font-semibold text-ods-text-secondary text-h5">{label}</Label>}

      <div className="w-full">
        <DatePicker
          selected={value}
          onChange={onChange}
          showTimeSelect={showTimeSelect}
          timeFormat={timeFormat}
          timeIntervals={timeIntervals}
          dateFormat={dateFormat}
          placeholderText={placeholder}
          disabled={disabled}
          wrapperClassName="w-full"
          className={inputClassName}
        />
      </div>

      {/* oxlint-disable-next-line flamingo/no-inline-style-element -- Older than the rule. Move the CSS to the
       * Tailwind preset or a stylesheet when you work on this component. */}
      <style
        dangerouslySetInnerHTML={{
          __html: `
        .react-datepicker-wrapper {
          width: 100% !important;
          display: block !important;
        }

        .react-datepicker__input-container {
          width: 100% !important;
        }

        .react-datepicker__input-container input {
          width: 100% !important;
        }

        /* Dark theme for calendar popup */
        .react-datepicker-popper {
          z-index: 9999 !important;
        }

        .react-datepicker {
          background-color: #212121 !important;
          border: 1px solid #3A3A3A !important;
          color: #FAFAFA !important;
          z-index: 9999 !important;
        }

        .react-datepicker__header {
          background-color: #2A2A2A !important;
          border-bottom: 1px solid #3A3A3A !important;
          color: #FAFAFA !important;
        }

        .react-datepicker__current-month {
          color: #FAFAFA !important;
        }

        .react-datepicker__day-name {
          color: #888888 !important;
        }

        .react-datepicker__day {
          color: #FAFAFA !important;
        }

        .react-datepicker__day:hover {
          background-color: #3A3A3A !important;
        }

        .react-datepicker__day--selected {
          background-color: #FFC008 !important;
          color: #000000 !important;
        }

        .react-datepicker__day--keyboard-selected {
          background-color: #FFC008 !important;
          color: #000000 !important;
        }

        .react-datepicker__time-container {
          border-left: 1px solid #3A3A3A !important;
        }

        .react-datepicker__time {
          background: #212121 !important;
        }

        .react-datepicker__time-box {
          width: 85px !important;
        }

        .react-datepicker-time__header {
          background-color: #2A2A2A !important;
          color: #FAFAFA !important;
        }

        .react-datepicker__time-list-item {
          color: #FAFAFA !important;
        }

        .react-datepicker__time-list-item:hover {
          background-color: #3A3A3A !important;
        }

        .react-datepicker__time-list-item--selected {
          background-color: #FFC008 !important;
          color: #000000 !important;
        }

        .react-datepicker__navigation {
          top: 1rem !important;
        }

        .react-datepicker__navigation--previous {
          border-right-color: #888888 !important;
        }

        .react-datepicker__navigation--next {
          border-left-color: #888888 !important;
        }
      `,
        }}
      />
    </div>
  );
}
