/** @type {import('tailwindcss').Config} */
export default {
  darkMode: "class",
  content: ["./index.html", "./src/**/*.{js,ts,jsx,tsx}"],
  theme: {
    extend: {
      colors: {
        navy: "#0F172A",
        ink: "#0F172A",
        canvas: "#F8FAFC",
        surface: "#FFFFFF",
        primary: {
          DEFAULT: "#1A56DB",
          hover: "#1E40AF",
        },
        accent: {
          DEFAULT: "#EA580C",
          light: "#F97316",
        },
        success: {
          DEFAULT: "#15803D",
          light: "#16A34A",
        },
        muted: "#64748B",
        night: {
          bg: "#080D1A",
          surface: "#0F172A",
          elevated: "#162033",
          border: "#1E293B",
          primary: "#3B82F6",
        },
      },
      fontFamily: {
        sans: ["Inter", "system-ui", "sans-serif"],
        mono: ["ui-monospace", "SFMono-Regular", "Menlo", "monospace"],
      },
      boxShadow: {
        soft: "0 1px 2px rgba(15, 23, 42, 0.04), 0 8px 24px -12px rgba(15, 23, 42, 0.08)",
        glow: "0 0 0 1px rgba(26, 86, 219, 0.14), 0 12px 32px -12px rgba(26, 86, 219, 0.24)",
      },
    },
  },
  plugins: [],
}
