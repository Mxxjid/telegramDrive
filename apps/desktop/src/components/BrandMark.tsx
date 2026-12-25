import { useId } from "react";

interface BrandMarkProps {
  className?: string;
}

/**
 * Exact 1:1 SVG conversion of the Android adaptive launcher icon
 * (`ic_launcher_background.xml` + `ic_launcher_foreground.xml`).
 */
export function BrandMark({ className = "h-9 w-9" }: BrandMarkProps) {
  const uid = useId().replace(/:/g, "");
  const clipId = `td-sq-${uid}`;
  const bgId = `td-bg-${uid}`;
  const glowId = `td-glow-${uid}`;
  const cloudId = `td-cloud-${uid}`;
  const shelfId = `td-shelf-${uid}`;

  return (
    <svg
      xmlns="http://www.w3.org/2000/svg"
      viewBox="12 12 84 84"
      className={className}
      aria-label="TelegramDrive"
    >
      <defs>
        <clipPath id={clipId}>
          <rect x="12" y="12" width="84" height="84" rx="20" ry="20" />
        </clipPath>
        <linearGradient id={bgId} x1="0" y1="0" x2="108" y2="108" gradientUnits="userSpaceOnUse">
          <stop offset="0" stopColor="#101218" />
          <stop offset="1" stopColor="#07070A" />
        </linearGradient>
        <radialGradient id={glowId} cx="54" cy="46" r="46" gradientUnits="userSpaceOnUse">
          <stop offset="0" stopColor="#38BDF8" stopOpacity="0.15" />
          <stop offset="0.55" stopColor="#0284C7" stopOpacity="0.055" />
          <stop offset="1" stopColor="#09090B" stopOpacity="0" />
        </radialGradient>
        <linearGradient id={cloudId} x1="30" y1="28" x2="84" y2="64" gradientUnits="userSpaceOnUse">
          <stop offset="0" stopColor="#67E8F9" />
          <stop offset="0.48" stopColor="#38BDF8" />
          <stop offset="1" stopColor="#0284C7" />
        </linearGradient>
        <linearGradient id={shelfId} x1="33" y1="69" x2="75" y2="76" gradientUnits="userSpaceOnUse">
          <stop offset="0" stopColor="#0284C7" />
          <stop offset="1" stopColor="#38BDF8" />
        </linearGradient>
      </defs>
      <g clipPath={`url(#${clipId})`}>
        <rect x="0" y="0" width="108" height="108" fill={`url(#${bgId})`} />
        <circle cx="54" cy="54" r="46" fill={`url(#${glowId})`} />
        <rect
          x="12.6"
          y="12.6"
          width="82.8"
          height="82.8"
          rx="19.4"
          ry="19.4"
          fill="none"
          stroke="#38BDF8"
          strokeOpacity="0.22"
          strokeWidth="1.2"
        />
        <path
          d="M35.5,63.5h36.5c6.6,0 12,-5.4 12,-12c0,-6 -4.5,-11 -10.3,-11.9C71.5,33.2 65.4,28.8 58.1,28.8c-8.8,0 -16,6.8 -16.7,15.4C35.2,44.9 30.5,50.1 30.5,56.5c0,3.9 2.2,7 5,7z"
          fill={`url(#${cloudId})`}
        />
        <path
          d="M54,42.5l-9.2,9.2l2.7,2.7l4.6,-4.6V59h3.8v-9.2l4.6,4.6l2.7,-2.7z"
          fill="#09090B"
        />
        <path
          d="M36,69h36a3,3 0,0 1,3 3v1a3,3 0,0 1,-3 3H36a3,3 0,0 1,-3 -3v-1a3,3 0,0 1,3 -3z"
          fill={`url(#${shelfId})`}
        />
        <circle cx="40.5" cy="72.5" r="1.5" fill="#09090B" />
      </g>
    </svg>
  );
}
