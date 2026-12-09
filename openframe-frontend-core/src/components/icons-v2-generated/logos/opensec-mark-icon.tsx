import type { SVGProps } from "react";
export interface OpensecMarkIconProps
  extends Omit<SVGProps<SVGSVGElement>, "width" | "height"> {
  className?: string;
  size?: number;
  color?: string;
}
export function OpensecMarkIcon({
  className = "",
  size = 24,
  color = "var(--ods-accent)",
  ...props
}: OpensecMarkIconProps) {
  return (
    <svg
      xmlns="http://www.w3.org/2000/svg"
      fill="none"
      viewBox="0 0 120 120"
      width={size}
      height={size}
      className={className}
      {...props}
    >
      <path
        fill={color}
        fillRule="evenodd"
        d="m60 8 42 14v34c0 27.6-17.8 46.2-42 56-24.2-9.8-42-28.4-42-56V22zM38.5 57.5 47 49l9 9 19-19 8.5 8.5L56 75z"
        clipRule="evenodd"
      />
    </svg>
  );
}
