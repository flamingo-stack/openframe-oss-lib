import type { SVGProps } from "react";
export interface OpensecMarkIconProps
  extends Omit<SVGProps<SVGSVGElement>, "width" | "height"> {
  className?: string;
  size?: number;
  color?: string;
  tertiaryColor?: string;
}
export function OpensecMarkIcon({
  className = "",
  size = 24,
  color = "var(--color-text-primary)",
  tertiaryColor = "var(--ods-open-yellow-base)",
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
        d="M113.181 7.376V29.89a3.094 3.094 0 0 1-3.105 3.106h-6.987a3.095 3.095 0 0 1-3.106-3.106V16.304a3.105 3.105 0 0 0-3.105-3.106H23.122a3.105 3.105 0 0 0-3.105 3.106v47.048c0 8.99 4.394 17.422 11.754 22.577l26.443 18.509c1.072.745 2.5.745 3.572 0l26.443-18.51a27.58 27.58 0 0 0 11.754-22.576 2.4 2.4 0 0 1 2.407-2.407h8.385a2.4 2.4 0 0 1 2.406 2.407c0 13.291-6.49 25.76-17.39 33.384l-31.117 21.785a8.12 8.12 0 0 1-9.348 0L24.21 96.736A40.75 40.75 0 0 1 6.82 63.352V7.376A7.38 7.38 0 0 1 14.193 0h91.612a7.38 7.38 0 0 1 7.375 7.376"
      />
      <path
        fill={color}
        d="M38.262 25.232c0-.87.698-1.553 1.552-1.553l40.372.032c.854 0 1.552.698 1.552 1.552v6.196c0 .838-.698 1.537-1.552 1.537l-40.372-.031a1.557 1.557 0 0 1-1.552-1.553z"
      />
      <path
        fill={tertiaryColor}
        d="M38.262 43.865c0-.854.698-1.553 1.552-1.553h71.427c.854 0 1.552.699 1.552 1.553v6.211c0 .854-.698 1.553-1.552 1.553H39.814a1.557 1.557 0 0 1-1.552-1.553z"
      />
      <path
        fill={color}
        d="M38.262 62.498c0-.854.698-1.553 1.552-1.553h27.95c.854 0 1.553.699 1.553 1.553v6.21c0 .855-.7 1.554-1.553 1.554h-27.95a1.557 1.557 0 0 1-1.552-1.553z"
      />
    </svg>
  );
}
