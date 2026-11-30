import type { SVGProps } from "react";
export interface ApolloLogoIconProps
  extends Omit<SVGProps<SVGSVGElement>, "width" | "height"> {
  className?: string;
  size?: number;
  color?: string;
  secondaryColor?: string;
}
export function ApolloLogoIcon({
  className = "",
  size = 24,
  color = "var(--social-apollo)",
  secondaryColor = "var(--social-apollo-mark)",
  ...props
}: ApolloLogoIconProps) {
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
        fill={secondaryColor}
        d="m12.34 8.79.87.21.34-6h-3.1Zm2.17 1.18.46.77 4.49-4.01-2.19-2.19Zm.7 2.37-.21.87 6 .34v-3.1Zm-1.18 2.17-.77.46 4.01 4.49 2.19-2.19Zm-2.37.7-.87-.21-.34 6h3.1Zm-2.17-1.18-.46-.77-4.49 4.01 2.19 2.19Zm-.7-2.37.21-.87-6-.34v3.1Zm1.18-2.17.77-.46-4.01-4.49-2.19 2.19Z"
      />
    </svg>
  );
}
