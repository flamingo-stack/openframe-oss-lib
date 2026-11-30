import type { SVGProps } from "react";
export interface FindymailLogoIconProps
  extends Omit<SVGProps<SVGSVGElement>, "width" | "height"> {
  className?: string;
  size?: number;
  color?: string;
  secondaryColor?: string;
}
export function FindymailLogoIcon({
  className = "",
  size = 24,
  color = "var(--color-text-primary)",
  secondaryColor = "var(--social-findymail)",
  ...props
}: FindymailLogoIconProps) {
  return (
    <svg
      xmlns="http://www.w3.org/2000/svg"
      width={size}
      height={size}
      fill="none"
      viewBox="0 0 24 24"
      className={className}
      {...props}
    >
      <path
        fill={color}
        fillRule="evenodd"
        d="M4 4h16a3 3 0 0 1 3 3v10a3 3 0 0 1-3 3H4a3 3 0 0 1-3-3V7a3 3 0 0 1 3-3m0 2a1 1 0 0 0-1 1v10a1 1 0 0 0 1 1h16a1 1 0 0 0 1-1V7a1 1 0 0 0-1-1z"
        clipRule="evenodd"
      />
      <path
        stroke={color}
        strokeLinecap="round"
        strokeWidth={1.8}
        d="m4.8 7.2 2.2 2m12.2-2-2.2 2"
      />
      <path
        fill={secondaryColor}
        d="m12 16.2-3.4-3.3a2.1 2.1 0 0 1 3-3l.4.4.4-.4a2.1 2.1 0 0 1 3 3z"
      />
    </svg>
  );
}
