/**
 * Warm ivory/lavender/mustard vector illustrations for the Faculty Portal.
 */
export function FacultyWelcomeIllustration({ className = '' }: { className?: string }) {
  return (
    <svg
      viewBox="0 0 320 156"
      fill="none"
      xmlns="http://www.w3.org/2000/svg"
      aria-hidden="true"
      className={className}
    >
      {/* Soft lavender background organic shapes */}
      <ellipse cx="195" cy="84" rx="108" ry="58" fill="#E6DCF6" fillOpacity="0.65" />
      <circle cx="96" cy="48" r="24" fill="#F0EBF8" />
      <rect x="64" y="130" width="212" height="10" rx="5" fill="#DCCFF2" />

      {/* Stacked books on the left */}
      <rect x="66" y="108" width="66" height="22" rx="4" fill="#FFBC1A" />
      <rect x="72" y="114" width="54" height="4" rx="2" fill="#FFF3CC" fillOpacity="0.8" />
      <rect x="74" y="88" width="62" height="20" rx="4" fill="#8966BD" />
      <rect x="80" y="94" width="48" height="3.5" rx="1.75" fill="#F0EBF8" fillOpacity="0.85" />
      <rect x="78" y="72" width="52" height="16" rx="4" fill="#6C4B9E" />

      {/* Laptop base & screen */}
      <rect x="134" y="42" width="102" height="72" rx="8" fill="#5D3E8E" />
      <rect x="142" y="50" width="86" height="56" rx="4" fill="#FDF8EC" />
      {/* Code symbol inside screen */}
      <path
        d="M173 71L162 78L173 85M197 71L208 78L197 85M189 67L181 89"
        stroke="#6C4B9E"
        strokeWidth="3.5"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
      <path d="M122 114H248L240 130H130L122 114Z" fill="#8966BD" />
      <rect x="172" y="119" width="26" height="4" rx="2" fill="#E6DCF6" />

      {/* Mustard coffee mug */}
      <rect x="234" y="104" width="22" height="26" rx="4" fill="#FFBC1A" />
      <path
        d="M256 110H260C262.761 110 265 112.239 265 115V119C265 121.761 262.761 124 260 124H256"
        stroke="#D99900"
        strokeWidth="3"
        strokeLinecap="round"
      />

      {/* Potted plant on the right */}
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

export function SidebarSecurityWave({ className = '' }: { className?: string }) {
  return (
    <svg
      viewBox="0 0 256 90"
      fill="none"
      xmlns="http://www.w3.org/2000/svg"
      aria-hidden="true"
      className={className}
    >
      <path
        d="M0 32C44 10 92 52 146 28C194 7 228 18 256 34V90H0V32Z"
        fill="#C9B3EA"
        fillOpacity="0.48"
      />
      <path
        d="M0 48C54 24 104 66 164 42C208 24 234 38 256 50V90H0V48Z"
        fill="#FFBC1A"
        fillOpacity="0.28"
      />
      <path
        d="M0 62C66 44 118 76 184 54C218 42 240 52 256 60V90H0V62Z"
        fill="#8966BD"
        fillOpacity="0.32"
      />
    </svg>
  );
}
