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
      viewBox="0 0 24 24"
      width={size}
      height={size}
      className={className}
      {...props}
    >
      <path
        fill={color}
        fillRule="evenodd"
        d="M12 1c6.075 0 11 4.925 11 11s-4.925 11-11 11S1 18.075 1 12 5.925 1 12 1m0 3.6a7.4 7.4 0 1 0 0 14.8 7.4 7.4 0 0 0 0-14.8m-.95 8a2.6 2.6 0 1 1 1.9 0l.65 4c.06.38-.2.6-.5.6h-2.2c-.3 0-.56-.22-.5-.6Z"
        clipRule="evenodd"
      />
    </svg>
  );
}
