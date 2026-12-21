/** @type {import('tailwindcss').Config} */
export default {
  content: ['./index.html', './src/**/*.{ts,tsx}'],
  theme: {
    extend: {
      fontFamily: {
        serif: ['"Source Serif 4"', 'Georgia', 'serif'],
        sans: ['"Plus Jakarta Sans"', 'system-ui', 'sans-serif'],
        mono: ['"IBM Plex Mono"', 'ui-monospace', 'monospace'],
      },
      colors: {
        ivory: '#FAF8F3',
        parchment: '#F3EFE6',
        paper: '#FFFFFF',
        rule: '#DDD6C8',
        ruleDark: '#BFB6A3',
        oxford: {
          950: '#081529',
          900: '#0D1F3C',
          800: '#18335E',
          50: '#EEF2F8',
        },
        crimson: {
          800: '#6E1630',
          700: '#8B1E3F',
          200: '#F5C2CF',
          50: '#FDF2F4',
        },
        sage: {
          700: '#1F6E4A',
          200: '#B8DEC9',
          50: '#EFF8F3',
        },
        ochre: {
          700: '#9E6012',
          200: '#EED6A1',
          50: '#FDF8EC',
        },
        charcoal: '#191E28',
        graphite: '#4A5260',
        ash: '#6E7785',
      },
    },
  },
  plugins: [],
};