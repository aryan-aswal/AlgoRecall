import { lazy, Suspense } from "react";
import { BrowserRouter, Routes, Route, Navigate } from "react-router-dom";
import { AuthProvider } from "./lib/auth-context";
import { isDesktop } from "./lib/desktop";
import { Toaster } from "sonner";
import LoginPage from "./pages/Login";
import AppLayout from "./components/AppLayout";
import Dashboard from "./pages/Dashboard";
import Library from "./pages/Library";
import AddPlan from "./pages/AddPlan";
import Calendar from "./pages/Calendar";
import Analytics from "./pages/Analytics";
import Settings from "./pages/Settings";
import Profiles from "./pages/Profiles";
import { PageSkeleton } from "./components/mac";

// Loaded on demand: it carries the Markdown renderer and syntax highlighter.
const ProblemDetail = lazy(() => import("./pages/ProblemDetail"));

export default function App() {
  return (
    <AuthProvider>
      <BrowserRouter>
        <Routes>
          {/* The macOS app signs in automatically, so it has no login screen. */}
          <Route path="/login" element={isDesktop ? <Navigate to="/" replace /> : <LoginPage />} />
          <Route element={<AppLayout />}>
            <Route index element={<Dashboard />} />
            <Route path="library" element={<Library />} />
            <Route path="add" element={<AddPlan />} />
            <Route path="calendar" element={<Calendar />} />
            <Route path="analytics" element={<Analytics />} />
            <Route path="profiles" element={<Profiles />} />
            <Route path="problems/:id" element={<Suspense fallback={<PageSkeleton />}><ProblemDetail /></Suspense>} />
            <Route path="settings" element={<Settings />} />
          </Route>
          <Route path="*" element={<Navigate to="/" replace />} />
        </Routes>
      </BrowserRouter>
      <Toaster
        position="top-right"
        offset={64}
        toastOptions={{
          classNames: {
            toast: "!rounded-xl !bg-popover !backdrop-blur-2xl !border-0 !text-foreground !text-sm !shadow-[0_10px_40px_rgba(0,0,0,0.18),0_0_0_0.5px_rgba(0,0,0,0.15)] dark:!shadow-[0_10px_40px_rgba(0,0,0,0.5),0_0_0_0.5px_rgba(255,255,255,0.15)]",
            description: "!text-muted-foreground",
            success: "[&_[data-icon]]:!text-[var(--sys-green)]",
            error: "[&_[data-icon]]:!text-[var(--sys-red)]",
          },
        }}
      />
    </AuthProvider>
  );
}
