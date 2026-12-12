import type { SVGProps } from "react";
export interface OpensecMarkIconProps
  extends Omit<SVGProps<SVGSVGElement>, "width" | "height"> {
  className?: string;
  size?: number;
  color?: string;
  tertiaryColor?: string;
  secondaryColor?: string;
}
/**
 * OpenSec's temporary mark, drawn in the Open family's geometry (OpenMSP's and OpenFrame's): the accent frame behind,
 * the front piece in the text colour, here a shield with a keyhole.
 */
export function OpensecMarkIcon({
  className = "",
  size = 24,
  color = "var(--color-text-primary)",
  tertiaryColor = "var(--ods-open-yellow-base)",
  secondaryColor = "var(--color-bg)",
  ...props
}: OpensecMarkIconProps) {
  return (
    <svg
      xmlns="http://www.w3.org/2000/svg"
      fill="none"
      viewBox="0 0 97 96"
      width={size}
      height={size}
      className={className}
      {...props}
    >
      <path fill={tertiaryColor} d="M73.933 0a3.2 3.2 0 0 1 3.2 3.2v51.2a3.2 3.2 0 0 1-3.2 3.2h-70.4a3.2 3.2 0 0 1-3.2-3.2V3.2a3.2 3.2 0 0 1 3.2-3.2zM10.108 47.65a.8.8 0 0 0 .8.8h55.65a.8.8 0 0 0 .8-.8V9.95a.8.8 0 0 0-.8-.8h-55.65a.8.8 0 0 0-.8.8z" />
      <path fill={secondaryColor} d="M22.7 19.2H93.1A3.2 3.2 0 0 1 96.3 22.4V57C96.3 74 80 86 57.9 95.6 35.8 86 19.5 74 19.5 57V22.4A3.2 3.2 0 0 1 22.7 19.2Z" />
      <path fill={color} fillRule="evenodd" clipRule="evenodd" d="M22.7 19.2H93.1A3.2 3.2 0 0 1 96.3 22.4V57C96.3 74 80 86 57.9 95.6 35.8 86 19.5 74 19.5 57V22.4A3.2 3.2 0 0 1 22.7 19.2ZM29.1 28.8H86.7V56.6C86.7 69 75 78.5 57.9 85.2 40.8 78.5 29.1 69 29.1 56.6Z" />
      <path fill={color} d="M57.9 38.4a7.2 7.2 0 0 1 3.4 13.55L63.6 66.4H52.2l2.3-14.45A7.2 7.2 0 0 1 57.9 38.4Z" />
    </svg>
  );
}
