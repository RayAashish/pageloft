import React from 'react';
import { LogoVariantSpec } from '../../services/daily-logo-service';

interface Props {
  variant: LogoVariantSpec;
  size?: number;
  className?: string;
}

export const PageLoftLogo: React.FC<Props> = ({ variant, size = 34, className = '' }) => {
  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 120 120"
      fill="none"
      aria-label={`PageLoft logo (${variant.label})`}
      className={`shrink-0 ${className}`}
    >
      <rect
        x="6"
        y="6"
        width="108"
        height="108"
        rx="28"
        fill="#FFFFFF"
        stroke="#E5E7EB"
        strokeWidth="4"
      />
      <path
        d="M22 33 C36 28, 50 32, 60 41 C70 32, 84 28, 98 33 L98 84 C84 79, 70 83, 60 92 C50 83, 36 79, 22 84 Z"
        fill={variant.bookHex}
      />
      <line
        x1="60"
        y1="41"
        x2="60"
        y2="91"
        stroke="#FFFFFF"
        strokeWidth="3.2"
        strokeLinecap="round"
      />
      <rect x="68" y="48" width="21" height="6.5" rx="3.25" fill={variant.barsHex} />
      <rect x="68" y="60" width="15" height="6.5" rx="3.25" fill={variant.barsHex} />
    </svg>
  );
};
