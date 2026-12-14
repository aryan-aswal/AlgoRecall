import React, { createContext, useContext, useState, useEffect, useCallback } from "react";
import { login as apiLogin, register as apiRegister, getProfile, setToken, clearToken, type Profile } from "./api";
import { desktop, isDesktop } from "./desktop";

interface AuthContextType {
  user: Profile | null;
  loading: boolean;
  error: string | null;
  /** True on the desktop app's first launch, until the welcome sheet is dismissed. */
  isNewProfile: boolean;
  login: (username: string, password: string) => Promise<void>;
  register: (username: string, email: string, password: string, phoneNumber?: string) => Promise<void>;
  logout: () => void;
  setUser: (user: Profile) => void;
  dismissWelcome: () => void;
}

export const AuthContext = createContext<AuthContextType>({
  user: null,
  loading: true,
  error: null,
  isNewProfile: false,
  login: async () => {},
  register: async () => {},
  logout: () => {},
  setUser: () => {},
  dismissWelcome: () => {},
});

export function AuthProvider({ children }: { children: React.ReactNode }) {
  const [user, setUser] = useState<Profile | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [isNewProfile, setIsNewProfile] = useState(false);

  useEffect(() => {
    if (desktop) {
      // The macOS app has a single local profile and signs in automatically.
      desktop.getSession()
        .then(async ({ token, isNew }) => {
          setToken(token);
          setIsNewProfile(isNew);
          setUser(await getProfile());
        })
        .catch((e) => setError(String(e?.message || e)))
        .finally(() => setLoading(false));
      return;
    }

    const token = localStorage.getItem("token");
    if (token) {
      getProfile()
        .then(setUser)
        .catch(() => setUser(null)) // a 401 already cleared the token in fetchAPI; keep it on network errors
        .finally(() => setLoading(false));
    } else {
      setLoading(false);
    }
  }, []);

  const login = useCallback(async (username: string, password: string) => {
    await apiLogin(username, password);
    setUser(await getProfile());
  }, []);

  const register = useCallback(async (username: string, email: string, password: string, phoneNumber?: string) => {
    await apiRegister(username, email, password, phoneNumber);
    setUser(await getProfile());
  }, []);

  const logout = useCallback(() => {
    if (isDesktop) return;
    clearToken();
    setUser(null);
    window.location.href = "/login";
  }, []);

  const dismissWelcome = useCallback(() => {
    setIsNewProfile(false);
    desktop?.markWelcomed();
  }, []);

  return (
    <AuthContext.Provider value={{ user, loading, error, isNewProfile, login, register, logout, setUser, dismissWelcome }}>
      {children}
    </AuthContext.Provider>
  );
}

export function useAuth() {
  return useContext(AuthContext);
}
