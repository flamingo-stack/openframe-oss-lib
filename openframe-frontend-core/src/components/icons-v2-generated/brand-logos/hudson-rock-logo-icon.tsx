import type { SVGProps } from "react";
export interface HudsonRockLogoIconProps
  extends Omit<SVGProps<SVGSVGElement>, "width" | "height"> {
  className?: string;
  size?: number;
  color?: string;
  secondaryColor?: string;
}
export function HudsonRockLogoIcon({
  className = "",
  size = 24,
  color = "var(--social-hudson-rock)",
  secondaryColor = "var(--social-hudson-rock-mark)",
  ...props
}: HudsonRockLogoIconProps) {
  return (
    <svg
      xmlns="http://www.w3.org/2000/svg"
      width={size}
      height={size}
      fill="none"
      viewBox="0 0 256 256"
      className={className}
      {...props}
    >
      <circle cx={128} cy={128} r={128} fill={color} />
      <circle
        cx={128}
        cy={128}
        r={104}
        stroke={secondaryColor}
        strokeWidth={12}
      />
      <path
        stroke={secondaryColor}
        strokeWidth={12}
        d="M84 64v54m0-54h17a14.5 14.5 0 0 1 0 29H84m16 0 17 25"
      />
      <ellipse
        cx={157}
        cy={91}
        stroke={secondaryColor}
        strokeWidth={12}
        rx={20}
        ry={24}
      />
      <path
        stroke={secondaryColor}
        strokeWidth={12}
        d="M114.1 148a20 24 0 1 0 0 34M141 138v54m34-54-31 30m12-10 21 34"
      />
    </svg>
  );
}
