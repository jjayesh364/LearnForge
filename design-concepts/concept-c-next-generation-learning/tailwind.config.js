/** @type {import('tailwindcss').Config} */
export default {
  content: ['./index.html', './src/**/*.{ts,tsx}'],
  theme: {
    extend: {
      fontFamily: {
        display: ['Space Grotesk', 'system-ui', 'sans-serif'],
        sans: ['DM Sans', 'system-ui', 'sans-serif'],
        mono: ['Fira Code', 'ui-monospace', 'monospace'],
      },
      colors: {
        alabaster: '#F9FAFB',
        surface: '#FFFFFF',
        wash: '#F3F4F6',
        stroke: '#E5E7EB',
        strokeStrong: '#D1D5DB',
        iris: {
          700: '#4338CA',
          600: '#4F46E5',
          100: '#E0E7FF',
          50: '#EEF2FF',
        },
        mint: {
          700: '#047857',
          600: '#059669',
          200: '#A7F3D0',
          50: '#ECFDF5',
        },
        amberPulse: {
          700: '#B45309',
          200: '#FDE68A',
          50: '#FFFBEB',
        },
        graphite: '#111827',
        slateText: '#4B5563',
        mutedText: '#6B7280',
      },
    },
  },
  plugins: [],
};