/** @type {import('tailwindcss').Config} */
export default {
  darkMode: "class",
  content: ["./index.html", "./src/**/*.{js,ts,jsx,tsx}"],
  theme: {
    extend: {
      colors: {
        navy: "#0f2140",
        primary: "#1a3a5c",
        accent: "#ff6b35",
        muted: "#64748b",
        night: {
          bg: "#080d1a",
          surface: "#0f172a",
          elevated: "#162033",
          border: "#1e293b",
          primary: "#3b82f6",
        },
      },
      fontFamily: {
        sans: ["Inter", "system-ui", "sans-serif"],
        mono: ["ui-monospace", "SFMono-Regular", "Menlo", "monospace"],
      },
      boxShadow: {
        soft: "0 1px 2px rgba(15, 23, 42, 0.04), 0 8px 24px -12px rgba(15, 23, 42, 0.1)",
        glow: "0 0 0 1px rgba(59, 130, 246, 0.15), 0 12px 32px -12px rgba(37, 99, 235, 0.25)",
      },
    },
  },
  plugins: [],
}
