/** @type {import('tailwindcss').Config} */
export default {
  content: ['./index.html', './src/**/*.{ts,tsx}'],
  theme: {
    extend: {
      fontFamily: {
        sans: ['IBM Plex Sans', 'system-ui', 'sans-serif'],
        mono: ['IBM Plex Mono', 'ui-monospace', 'monospace'],
      },
      colors: {
        mist: '#F3F5F8',
        surface: '#FFFFFF',
        tint: '#EAEEF3',
        steel: '#D8DFE8',
        steelStrong: '#BAC4D2',
        rail: '#111827',
        enterprise: {
          800: '#1E3A8A',
          700: '#1E40AF',
          600: '#1D4ED8',
          200: '#BFDBFE',
          50: '#EFF6FF',
        },
        tealOps: {
          700: '#0F766E',
          200: '#99F6E4',
          50: '#F0FDFA',
        },
        ink: '#0F172A',
        inkSub: '#475569',
        inkMuted: '#64748B',
      },
    },
  },
  plugins: [],
};