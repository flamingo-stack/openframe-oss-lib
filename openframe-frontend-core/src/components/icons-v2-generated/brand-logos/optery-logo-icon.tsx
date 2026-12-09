import type { SVGProps } from "react";
export interface OpteryLogoIconProps
  extends Omit<SVGProps<SVGSVGElement>, "width" | "height"> {
  className?: string;
  size?: number;
  color?: string;
}
export function OpteryLogoIcon({
  className = "",
  size = 24,
  color = "var(--social-optery)",
  ...props
}: OpteryLogoIconProps) {
  return (
    <svg
      xmlns="http://www.w3.org/2000/svg"
      width={size}
      height={size}
      fill="none"
      viewBox="-1.5 0 28 28"
      className={className}
      {...props}
    >
      <path
        fill={color}
        fillRule="evenodd"
        d="M0 3.784v10.147c0 10.146 12.488 14.048 12.488 14.048s12.488-3.902 12.488-14.048V3.784L12.488 0zm12.488 17.29a7.805 7.805 0 1 0 0-15.61 7.805 7.805 0 0 0 0 15.61"
        clipRule="evenodd"
      />
      <path
        stroke={color}
        strokeWidth={2}
        d="m8.585 13.27 2.602 2.34 5.203-4.682"
      />
    </svg>
  );
}
