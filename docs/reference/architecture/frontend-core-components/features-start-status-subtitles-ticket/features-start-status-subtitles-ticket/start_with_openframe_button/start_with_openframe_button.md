# Start With OpenFrame Button

`StartWithOpenFrameButton` is the module's branded trial-entry control. It forwards a ref to the shared button and extends the shared button contract with OpenFrame-specific modes, sizing, loading, logo colors, and a Beta badge.

## Responsibilities

- Render the default `Start Free Trial` call to action.
- Map `outline`, `yellow`, `pink`, `purple`, and `cyan` modes to shared button styles.
- Map `sm`, `md`, and `lg` to the shared button size vocabulary.
- Render the OpenFrame logo when not loading.
- Render the Beta status badge consistently.
- Permit custom cyan background and text colors.

## State Flow

The component is stateless. Consumers provide button props and receive ordinary button events. The `loading` prop is passed to the shared button and suppresses the left logo while loading.

## Source

[Start With OpenFrame Button Source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/start-with-openframe-button.tsx)
