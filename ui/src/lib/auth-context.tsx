import React, { createContext, useContext, useState, useEffect, useCallback } from "react";
import { getProfile, setToken, type Profile } from "./api";
import { desktop } from "./desktop";

interface AuthContextType {
  user: Profile | null;
  loading: boolean;
  error: string | null;
  /** True on first launch, until the welcome sheet is dismissed. */
  isNewProfile: boolean;
  setUser: (user: Profile) => void;
  dismissWelcome: () => void;
}

export const AuthContext = createContext<AuthContextType>({
  user: null,
  loading: true,
  error: null,
  isNewProfile: false,
  setUser: () => {},
  dismissWelcome: () => {},
});

export function AuthProvider({ children }: { children: React.ReactNode }) {
  const [user, setUser] = useState<Profile | null>(null);
  const [loading, setLoading] = useState(!!desktop);
  const [error, setError] = useState<string | null>(desktop ? null : "Open AlgoRecall from the Mac app.");
  const [isNewProfile, setIsNewProfile] = useState(false);

  // The Mac app has a single local profile and signs in automatically.
  useEffect(() => {
    if (!desktop) return;
    desktop.getSession()
      .then(async ({ token, isNew }) => {
        setToken(token);
        setIsNewProfile(isNew);
        setUser(await getProfile());
      })
      .catch((e) => setError(String(e?.message || e)))
      .finally(() => setLoading(false));
  }, []);

  const dismissWelcome = useCallback(() => {
    setIsNewProfile(false);
    desktop?.markWelcomed();
  }, []);

  return (
    <AuthContext.Provider value={{ user, loading, error, isNewProfile, setUser, dismissWelcome }}>
      {children}
    </AuthContext.Provider>
  );
}

export function useAuth() {
  return useContext(AuthContext);
}
