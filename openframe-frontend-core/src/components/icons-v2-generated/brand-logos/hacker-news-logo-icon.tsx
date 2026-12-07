import type { SVGProps } from "react";
export interface HackerNewsLogoIconProps
  extends Omit<SVGProps<SVGSVGElement>, "width" | "height"> {
  className?: string;
  size?: number;
  color?: string;
  secondaryColor?: string;
}
export function HackerNewsLogoIcon({
  className = "",
  size = 24,
  color = "var(--social-hacker-news)",
  secondaryColor = "var(--social-hacker-news-mark)",
  ...props
}: HackerNewsLogoIconProps) {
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
      <rect width={24} height={24} fill={color} rx={2} />
      <path
        fill={secondaryColor}
        d="M11.02 13.55 7.06 6h1.82l2.33 4.73c.04.08.08.18.12.28l.13.28.07.14.06.13c.1.22.19.43.25.63.12-.27.24-.56.38-.86s.28-.6.43-.9L14.99 6h1.69l-3.98 7.65V18h-1.68z"
      />
    </svg>
  );
}
