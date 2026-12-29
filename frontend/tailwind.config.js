/** @type {import('tailwindcss').Config} */
export default {
  content: ['./index.html', './src/**/*.{ts,tsx}'],
  theme: {
    extend: {
      fontFamily: {
        display: ['"Playfair Display"', '"Outfit"', 'Georgia', 'serif'],
        sans: ['"DM Sans"', '"Plus Jakarta Sans"', 'system-ui', '-apple-system', 'sans-serif'],
        mono: ['"JetBrains Mono"', 'ui-monospace', 'SFMono-Regular', 'monospace'],
      },
      colors: {
        canvas: 'var(--bg)',
        cream: 'var(--paper)',
        sand: {
          DEFAULT: 'var(--soft)',
          soft: 'var(--soft)',
          line: 'var(--line)',
          strong: 'var(--line-strong)',
        },
        mustard: {
          DEFAULT: 'var(--sand)',
          deep: 'var(--sand-ink)',
          tint: 'var(--sand)',
        },
        lavender: {
          DEFAULT: 'var(--purple)',
          deep: 'var(--purple-deep)',
          tint: 'var(--lav)',
          border: 'var(--lav-border)',
        },
        charcoal: {
          DEFAULT: 'var(--ink)',
          ink: 'var(--ink)',
          muted: 'var(--muted)',
          subtle: 'var(--muted)',
          editor: '#232325',
        },
        olive: {
          DEFAULT: 'var(--mint-ink)',
          tint: 'var(--mint)',
          border: 'var(--mint-border)',
        },
        terracotta: {
          DEFAULT: 'var(--rose-ink)',
          tint: 'var(--rose)',
          border: 'var(--rose-border)',
        },
      },
      borderRadius: {
        control: '8px',
        card: '12px',
        panel: '12px',
        pill: '9999px',
      },
      boxShadow: {
        card: 'var(--shadow)',
        shell: 'var(--shell-shadow)',
      },
    },
  },
  plugins: [],
};
