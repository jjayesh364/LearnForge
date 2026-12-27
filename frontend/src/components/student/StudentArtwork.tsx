/**
 * Warm ivory/lavender/mustard vector illustration for the Student Dashboard welcome banner.
 */
export function StudentWelcomeIllustration({ className = '' }: { className?: string }) {
  return (
    <svg
      viewBox="0 0 320 156"
      fill="none"
      xmlns="http://www.w3.org/2000/svg"
      aria-hidden="true"
      className={className}
    >
      <ellipse cx="195" cy="84" rx="108" ry="58" fill="#E6DCF6" fillOpacity="0.65" />
      <circle cx="96" cy="48" r="24" fill="#F0EBF8" />
      <rect x="64" y="130" width="212" height="10" rx="5" fill="#DCCFF2" />

      {/* Stacked books */}
      <rect x="68" y="108" width="64" height="22" rx="4" fill="#FFBC1A" />
      <rect x="74" y="114" width="52" height="4" rx="2" fill="#FFF3CC" fillOpacity="0.85" />
      <rect x="76" y="88" width="58" height="20" rx="4" fill="#8966BD" />
      <rect x="82" y="94" width="44" height="3.5" rx="1.75" fill="#F0EBF8" fillOpacity="0.85" />

      {/* Laptop */}
      <rect x="134" y="42" width="102" height="72" rx="8" fill="#5D3E8E" />
      <rect x="142" y="50" width="86" height="56" rx="4" fill="#FDF8EC" />
      {/* Graduation cap inside laptop screen */}
      <path d="M185 62L161 73L185 84L209 73L185 62Z" fill="#8966BD" />
      <path
        d="M170 78V89C170 92.5 176.7 95.5 185 95.5C193.3 95.5 200 92.5 200 89V78"
        fill="#6C4B9E"
      />
      <path d="M206 75V89" stroke="#FFBC1A" strokeWidth="2.5" strokeLinecap="round" />
      <circle cx="206" cy="91" r="2.5" fill="#FFBC1A" />
      <path d="M122 114H248L240 130H130L122 114Z" fill="#8966BD" />
      <rect x="172" y="119" width="26" height="4" rx="2" fill="#E6DCF6" />

      {/* Potted plant */}
      <path d="M266 106H290L286 130H270L266 106Z" fill="#8966BD" />
      <path
        d="M278 106C278 92 268 82 262 76C271 76 278 83 278 94C278 80 286 68 295 64C293 77 285 90 278 106Z"
        fill="#2F6B48"
      />
      <path
        d="M278 104C282 93 292 86 300 84C295 94 287 101 278 104Z"
        fill="#4A8C63"
      />
    </svg>
  );
}
