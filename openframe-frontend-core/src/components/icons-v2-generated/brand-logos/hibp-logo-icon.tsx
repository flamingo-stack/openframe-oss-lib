import type { SVGProps } from "react";
export interface HibpLogoIconProps
  extends Omit<SVGProps<SVGSVGElement>, "width" | "height"> {
  className?: string;
  size?: number;
  color?: string;
}
export function HibpLogoIcon({
  className = "",
  size = 24,
  color = "var(--color-text-primary)",
  ...props
}: HibpLogoIconProps) {
  return (
    <svg
      xmlns="http://www.w3.org/2000/svg"
      width={size}
      height={size}
      fill="none"
      viewBox="0 6.8 166 166"
      className={className}
      {...props}
    >
      <path
        fill={color}
        d="m160.421 100.871 4.987-25.726H132.98l-4.987 25.726zM117.756 100.871l4.987-25.726H90.316l-4.987 25.726zM66.36 145.857l6.727-34.723H40.66l-6.728 34.723zM32.427 100.871l13.008-67.045H13.007L0 100.87zM75.092 100.871l6.728-34.723H49.392l-6.728 34.723z"
      />
    </svg>
  );
}
