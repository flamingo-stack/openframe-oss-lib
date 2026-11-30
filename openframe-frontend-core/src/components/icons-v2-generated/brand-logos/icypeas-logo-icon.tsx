import type { SVGProps } from "react";
export interface IcypeasLogoIconProps
  extends Omit<SVGProps<SVGSVGElement>, "width" | "height"> {
  className?: string;
  size?: number;
  color?: string;
  secondaryColor?: string;
}
export function IcypeasLogoIcon({
  className = "",
  size = 24,
  color = "var(--social-icypeas)",
  secondaryColor = "var(--social-icypeas-mark)",
  ...props
}: IcypeasLogoIconProps) {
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
      <rect width={24} height={24} fill={color} rx={5} />
      <path
        stroke={secondaryColor}
        strokeLinecap="round"
        strokeWidth={2.2}
        d="M18.4 9.6a7 7 0 1 1-4-4.2"
      />
      <path
        fill={secondaryColor}
        d="M6.6 9.6h2v2h-2zm2 2h2v2h-2zm2 2h2v2h-2zm2-2h2v2h-2zm2-2h2v2h-2zm2-2h2v2h-2zm2-2h2v2h-2z"
      />
    </svg>
  );
}
