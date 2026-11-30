import type { SVGProps } from "react";
export interface ClayLogoIconProps
  extends Omit<SVGProps<SVGSVGElement>, "width" | "height"> {
  className?: string;
  size?: number;
  color?: string;
  tertiaryColor?: string;
  secondaryColor?: string;
}
export function ClayLogoIcon({
  className = "",
  size = 24,
  color = "var(--social-clay)",
  tertiaryColor = "var(--social-clay-yellow)",
  secondaryColor = "var(--social-clay-red)",
  ...props
}: ClayLogoIconProps) {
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
      <path fill={color} d="M2.5 20.5v-9a9.5 9.5 0 0 1 19 0v9z" />
      <path
        fill={secondaryColor}
        d="M6.5 20.5v-7a5.5 5.5 0 0 1 11 0v7z"
      />
      <path fill={tertiaryColor} d="M9.5 20.5v-5a2.5 2.5 0 0 1 5 0v5z" />
    </svg>
  );
}
