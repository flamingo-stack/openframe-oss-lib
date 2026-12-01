import type { SVGProps } from "react";
export interface MillionverifierLogoIconProps
  extends Omit<SVGProps<SVGSVGElement>, "width" | "height"> {
  className?: string;
  size?: number;
  color?: string;
  secondaryColor?: string;
}
export function MillionverifierLogoIcon({
  className = "",
  size = 24,
  color = "var(--color-text-primary)",
  secondaryColor = "var(--social-millionverifier)",
  ...props
}: MillionverifierLogoIconProps) {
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
      <path fill={color} d="M3 19.5V5h2.9l6.1 7.6v3.9L5.9 9v10.5z" />
      <path
        fill={secondaryColor}
        d="M12 12.6 18.1 5H21v14.5h-2.9V9L12 16.5z"
      />
    </svg>
  );
}
