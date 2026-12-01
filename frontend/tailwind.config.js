/** @type {import('tailwindcss').Config} */
export default {
  content: ['./index.html', './src/**/*.{ts,tsx}'],
  theme: {
    extend: {
      colors: {
        navy: {
          950: '#0b162c',
          900: '#112244',
          800: '#1b3564',
        },
      },
    },
  },
  plugins: [],
};
