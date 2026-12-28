'use client';

import { X, Plus } from 'lucide-react';
import { type KeyboardEvent, useId, useState } from 'react';
import { cn } from '../../utils/cn';
import { InteractiveSkeleton, TextLineSkeleton } from '../loading/unified-skeleton';
import { Badge } from './badge';
import { Button } from './button';
import { type FieldControlProps, fieldControlProps } from './field';
import { Input } from './input';
import { Label } from './label';
import { useLoadingScope } from './loading-scope';

/** The field's layout (label, the input with its Add button, the tags, the count), shared with its loading form. */
export const TAGS_INPUT_CLASS = 'space-y-2';
/** The input and its Add button on one line. */
export const TAGS_INPUT_ROW_CLASS = 'flex items-center gap-2';
/** Shrinks in a narrow column, so the Add button stays inside the form. */
const TAGS_INPUT_FIELD_CLASS = 'min-w-0 flex-1';
const ADD_LABEL = 'Add';

function AddButton({ onClick, disabled }: { onClick?: () => void; disabled: boolean }) {
  return (
    <Button
      type="button"
      variant="outline"
      onClick={onClick}
      disabled={disabled}
      leftIcon={<Plus className="h-4 w-4" />}
    >
      {ADD_LABEL}
    </Button>
  );
}

/** The tags under the input, loading and loaded: each is the shared badge, which keeps a known tag's room while it is read. */
function Tags({
  value,
  onRemove,
  disabled,
  badgeClassName,
  loading,
}: { onRemove?: (tag: string) => void } & Pick<TagsInputProps, 'value' | 'disabled' | 'badgeClassName' | 'loading'>) {
  if (value.length === 0) return null;
  return (
    <div className="flex flex-wrap gap-2">
      {value.map(tag => (
        <Badge
          key={tag}
          loading={loading}
          holdsContent
          className={cn('flex items-center gap-1 py-1 pl-2 pr-1', badgeClassName)}
        >
          {tag}
          {!disabled && (
            <Button
              variant="transparent"
              size="icon-inline"
              type="button"
              onClick={() => onRemove?.(tag)}
              aria-label={`Remove ${tag} tag`}
            >
              <X />
            </Button>
          )}
        </Badge>
      ))}
    </div>
  );
}

interface TagsInputProps extends FieldControlProps {
  value: string[];
  onChange: (tags: string[]) => void;
  placeholder?: string;
  className?: string;
  disabled?: boolean;
  maxTags?: number;
  inputClassName?: string;
  badgeClassName?: string;
  label?: string;
  /** The tags are still being read: the field draws its own loading form (also inside a loading scope). */
  loading?: boolean;
}

/** A field of tags. ONE switch: while its tags are read (`loading`, or a loading scope) its own loading form. */
export function TagsInput(props: TagsInputProps) {
  if (useLoadingScope() || props.loading) {
    return (
      <TagsInputSkeleton
        value={props.value}
        disabled={props.disabled}
        label={props.label}
        maxTags={props.maxTags}
        className={props.className}
        badgeClassName={props.badgeClassName}
      />
    );
  }
  return <LoadedTagsInput {...props} />;
}

function LoadedTagsInput({
  value = [],
  onChange,
  placeholder = 'Add a tag...',
  className,
  disabled = false,
  maxTags,
  inputClassName,
  badgeClassName,
  label,
  ...field
}: TagsInputProps) {
  const [inputValue, setInputValue] = useState('');
  const ownId = useId();
  const inputId = field.id ?? ownId;

  const handleAddTag = () => {
    const trimmedValue = inputValue.trim();

    if (!trimmedValue) return;

    // Check if tag already exists
    if (value.includes(trimmedValue)) {
      setInputValue('');
      return;
    }

    // Check max tags limit
    if (maxTags && value.length >= maxTags) {
      return;
    }

    onChange([...value, trimmedValue]);
    setInputValue('');
  };

  const handleRemoveTag = (tagToRemove: string) => {
    onChange(value.filter(tag => tag !== tagToRemove));
  };

  const handleKeyPress = (e: KeyboardEvent<HTMLInputElement>) => {
    if (e.key === 'Enter') {
      e.preventDefault();
      handleAddTag();
    }
  };

  return (
    <div className={cn(TAGS_INPUT_CLASS, className)}>
      {label && <Label htmlFor={inputId}>{label}</Label>}

      <div className={TAGS_INPUT_ROW_CLASS}>
        <Input
          {...fieldControlProps(field)}
          id={inputId}
          value={inputValue}
          onChange={e => setInputValue(e.target.value)}
          onKeyPress={handleKeyPress}
          placeholder={placeholder}
          disabled={disabled || (maxTags ? value.length >= maxTags : false)}
          className={cn(TAGS_INPUT_FIELD_CLASS, 'border-ods-border bg-ods-bg text-ods-text-primary', inputClassName)}
        />
        <AddButton
          onClick={handleAddTag}
          disabled={disabled || !inputValue.trim() || (maxTags ? value.length >= maxTags : false)}
        />
      </div>

      <Tags value={value} onRemove={handleRemoveTag} disabled={disabled} badgeClassName={badgeClassName} />

      {maxTags && (
        <p className="text-ods-text-secondary text-h6">
          {value.length}/{maxTags} tags
        </p>
      )}
    </div>
  );
}

/**
 * A `TagsInput` while its tags are read, in the field's own layout: the label and the Add button for real (the button
 * inert), the input's box and the tag count as skeletons. The tags depend on the record: a host that already knows them
 * passes them as `value`, and each keeps its own place and width as a skeleton; otherwise none is drawn.
 */
function TagsInputSkeleton({
  value = [],
  disabled,
  label,
  maxTags,
  className,
  badgeClassName,
}: Pick<TagsInputProps, 'disabled' | 'label' | 'maxTags' | 'className' | 'badgeClassName'> & { value?: string[] }) {
  return (
    <div className={cn(TAGS_INPUT_CLASS, className)}>
      {label && <Label>{label}</Label>}
      <div className={TAGS_INPUT_ROW_CLASS}>
        <InteractiveSkeleton.Input className={TAGS_INPUT_FIELD_CLASS} />
        <AddButton disabled />
      </div>
      <Tags value={value} disabled={disabled} badgeClassName={badgeClassName} loading />
      {maxTags ? <TextLineSkeleton type="h6" className="w-16" /> : null}
    </div>
  );
}
