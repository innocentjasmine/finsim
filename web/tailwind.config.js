/** @type {import('tailwindcss').Config} */
export default {
  darkMode: "class",
  content: ["./index.html", "./src/**/*.{ts,tsx}"],
  theme: {
    extend: {
      fontFamily: {
        sans: ['"Space Grotesk"', "system-ui", "-apple-system", "sans-serif"],
        mono: ['"JetBrains Mono"', "ui-monospace", "SFMono-Regular", "monospace"],
      },
      colors: {
        // Unified pine-charcoal (dark) & banknote-alabaster (light) neutral scale matching site/
        slate: {
          50: "#f4f5f2",
          100: "#eaece7",
          200: "#d5dad3",
          300: "#b6bfb4",
          400: "#93a39c",
          500: "#63726c",
          600: "#4b5551",
          700: "#2e423b",
          800: "#1e2d28",
          900: "#101916",
          950: "#09100e",
        },
        // Signal Vermilion primary action scale matching site/
        signal: {
          50: "#fff4ef",
          100: "#ffe5d9",
          200: "#ffc6ae",
          300: "#ffa07a",
          400: "#ff8559",
          500: "#ff6b35",
          600: "#b93c0c",
          700: "#a8380c",
          800: "#9c340e",
          900: "#7d2c10",
          950: "#441405",
        },
      },
    },
  },
  plugins: [],
};
