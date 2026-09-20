/** @type {import('tailwindcss').Config} */
export default {
  darkMode: "class",
  content: ["./index.html","./src/**/*.{js,ts,jsx,tsx}"],
  theme: {
    extend: {
      colors: {
        navy: "#0f2140",
        primary: "#1a3a5c",
        accent: "#ff6b35",
        muted: "#64748b",
        night: {
          bg: "#0B1120",
          surface: "#111827",
          elevated: "#172033",
          border: "#253047",
          primary: "#3B82F6",
        },
      },
      fontFamily: { sans: ["Inter","system-ui","sans-serif"], mono: ["ui-monospace","SFMono-Regular","Menlo","monospace"] }
    },
  },
  plugins: [],
}
