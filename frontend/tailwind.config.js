/** @type {import('tailwindcss').Config} */
export default {
  content: ['./index.html', './src/**/*.{ts,tsx}'],
  theme: {
    extend: {
      fontFamily: {
        display: ['"Outfit"', '"Plus Jakarta Sans"', 'system-ui', 'sans-serif'],
        sans: ['"Plus Jakarta Sans"', 'system-ui', '-apple-system', 'sans-serif'],
        mono: ['"JetBrains Mono"', 'ui-monospace', 'SFMono-Regular', 'monospace'],
      },
      colors: {
        cream: '#FDF8EC',
        sand: {
          DEFAULT: '#EEE8D4',
          soft: '#F6F1E2',
          line: '#E2DAC2',
          strong: '#C9BFA2',
        },
        mustard: {
          DEFAULT: '#FFBC1A',
          deep: '#D99900',
          tint: '#FFF3CC',
        },
        lavender: {
          DEFAULT: '#8966BD',
          deep: '#6C4B9E',
          tint: '#F0EBF8',
          border: '#CBBCE4',
        },
        charcoal: {
          DEFAULT: '#2C2C2C',
          ink: '#1F1F1F',
          muted: '#5E584E',
          subtle: '#787165',
          editor: '#232325',
        },
        olive: {
          DEFAULT: '#2F6B48',
          tint: '#EAF4ED',
          border: '#B8D8C4',
        },
        terracotta: {
          DEFAULT: '#A93A2B',
          tint: '#FCECE9',
          border: '#E9B9B2',
        },
      },
      borderRadius: {
        control: '2px',
        card: '2px',
        panel: '2px',
      },
    },
  },
  plugins: [],
};