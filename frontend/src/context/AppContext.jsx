import { createContext, useContext, useLayoutEffect, useState } from "react"

const AppContext = createContext(null);

function initialTheme() {
  try {
    return localStorage.getItem("samanvay_theme") || "light";
  } catch {
    return "light";
  }
}

function initialRole() {
  try {
    return localStorage.getItem("samanvay_role") || "citizen";
  } catch {
    return "citizen";
  }
}

function applyTheme(theme) {
  document.documentElement.classList.toggle("dark", theme === "dark");
  document.documentElement.style.colorScheme = theme === "dark" ? "dark" : "light";
}

export function AppProvider({ children }) {
  const [role, setRole] = useState(initialRole);
  const [theme, setTheme] = useState(initialTheme);

  // Apply synchronously before paint so theme never flashes or lags the toggle
  useLayoutEffect(() => {
    applyTheme(theme);
    try {
      localStorage.setItem("samanvay_theme", theme);
    } catch { /* private mode */ }
  }, [theme]);

  const switchRole = (r) => {
    setRole(r);
    try {
      localStorage.setItem("samanvay_role", r);
    } catch { /* private mode */ }
  };

  return (
    <AppContext.Provider value={{ role, setRole: switchRole, theme, setTheme, toggleTheme: () => setTheme((t) => (t === "dark" ? "light" : "dark")), isAdmin: role === "admin", isDark: theme === "dark" }}>
      {children}
    </AppContext.Provider>
  );
}

export function useApp() {
  const ctx = useContext(AppContext);
  if (!ctx) throw new Error("useApp must be used inside AppProvider");
  return ctx;
}
