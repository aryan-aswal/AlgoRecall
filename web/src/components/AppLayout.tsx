import { NavLink, Outlet, Navigate, useLocation, useNavigate } from "react-router-dom";
import { useAuth } from "../lib/auth-context";
import {
  Sun, Code2, BookOpen, PlusCircle, CalendarDays, BarChart3, Settings, LogOut, Bell, TriangleAlert,
} from "lucide-react";
import { useState, useEffect } from "react";
import { getDashboard, getNotifications, type Notification } from "../lib/api";
import { desktop, isDesktop } from "../lib/desktop";
import { cn } from "../lib/utils";
import { Avatar, Button, EmptyState, Spinner } from "./mac";
import { WelcomeSheet } from "./ProfileSheet";
import { displayNameOf } from "../lib/format";
import { ToolbarSlotContext } from "../lib/toolbar-slot";
import ErrorBoundary from "./ErrorBoundary";

const NAV_SECTIONS = [
  {
    title: "Study",
    items: [
      { to: "/", icon: Sun, label: "Today", end: true },
      { to: "/library", icon: BookOpen, label: "Study Plans" },
      { to: "/add", icon: PlusCircle, label: "New Plan" },
    ],
  },
  {
    title: "Insights",
    items: [
      { to: "/calendar", icon: CalendarDays, label: "Calendar" },
      { to: "/analytics", icon: BarChart3, label: "Analytics" },
      { to: "/profiles", icon: Code2, label: "Coding Profiles" },
    ],
  },
];

export default function AppLayout() {
  const { user, loading, error, logout, isNewProfile } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const [summary, setSummary] = useState<{ due: number } | null>(null);
  const [notifications, setNotifications] = useState<Notification[]>([]);
  const [showNotifs, setShowNotifs] = useState(false);
  const [toolbarSlot, setToolbarSlot] = useState<HTMLElement | null>(null);

  useEffect(() => {
    if (!user) return;
    const load = () => getNotifications().then(setNotifications).catch(() => {});
    load();
    const iv = setInterval(load, 60000);
    return () => clearInterval(iv);
  }, [user]);

  // Sidebar badge, refreshed whenever the user moves between sections.
  useEffect(() => {
    if (!user) return;
    getDashboard()
      .then((d) => setSummary({
        due: d.todayProblems.filter((p) => !p.solved && !p.skipped).length
          + d.revisionTasks.filter((r) => !r.solved && !r.skipped).length,
      }))
      .catch(() => {});
  }, [user, location.pathname]);

  // Menu bar items (⌘, ⌘1 …) navigate the app.
  useEffect(() => desktop?.onNavigate((route) => navigate(route)), [navigate]);

  if (loading) {
    return (
      <div className="h-full flex items-center justify-center drag-region bg-background">
        <Spinner size={24} />
      </div>
    );
  }

  if (error) {
    return (
      <div className="h-full flex items-center justify-center drag-region bg-background">
        <EmptyState icon={TriangleAlert} title="AlgoRecall couldn't open your profile" message={error}>
          <Button className="no-drag" onClick={() => window.location.reload()}>Try Again</Button>
        </EmptyState>
      </div>
    );
  }

  if (!user) return <Navigate to="/login" replace />;

  const name = displayNameOf(user);

  return (
    <div className="h-full flex">
      {/* Sidebar */}
      <aside className={cn(
        "w-[220px] shrink-0 flex flex-col select-none",
        isDesktop ? "bg-transparent" : "bg-sidebar border-r border-border",
      )}>
        <div className="h-[52px] shrink-0 drag-region flex items-center px-4">
          {!isDesktop && (
            <div className="flex items-center gap-2">
              <img src="/logo.svg" alt="" className="w-6 h-6" />
              <span className="text-sm font-semibold">AlgoRecall</span>
            </div>
          )}
        </div>

        <nav className="flex-1 overflow-auto px-2.5 pb-3 space-y-4">
          {NAV_SECTIONS.map((section) => (
            <div key={section.title}>
              <p className="px-2 mb-0.5 text-[11px] font-semibold text-muted-foreground/90">{section.title}</p>
              <div className="space-y-px">
                {section.items.map(({ to, icon: Icon, label, end }) => (
                  <NavLink
                    key={to}
                    to={to}
                    end={end}
                    draggable={false}
                    className={({ isActive }) => cn(
                      "flex items-center gap-2 h-7 px-2 rounded-md text-sm",
                      isActive ? "bg-selection font-medium" : "hover:bg-black/[0.03] dark:hover:bg-white/[0.04]",
                    )}
                  >
                    <Icon className="w-4 h-4 text-primary" strokeWidth={2} />
                    <span className="flex-1">{label}</span>
                    {to === "/" && summary && summary.due > 0 && (
                      <span className="min-w-[20px] h-[18px] px-1.5 rounded-full bg-black/[0.08] dark:bg-white/[0.12] text-[11px] font-semibold text-foreground/70 flex items-center justify-center tabular-nums">
                        {summary.due}
                      </span>
                    )}
                  </NavLink>
                ))}
              </div>
            </div>
          ))}
        </nav>

        <div className="p-2.5 space-y-px">
          <NavLink
            to="/settings"
            draggable={false}
            className={({ isActive }) => cn(
              "flex items-center gap-2 px-2 py-1.5 rounded-md",
              isActive ? "bg-selection" : "hover:bg-black/[0.03] dark:hover:bg-white/[0.04]",
            )}
          >
            <Avatar name={name} color={user.avatarColor} size={26} />
            <div className="flex-1 min-w-0">
              <p className="text-sm font-medium truncate leading-4">{name}</p>
              <p className="text-[11px] text-muted-foreground leading-4">Profile & Settings</p>
            </div>
            <Settings className="w-3.5 h-3.5 text-muted-foreground" />
          </NavLink>
          {!isDesktop && (
            <button onClick={logout}
              className="flex items-center gap-2 h-7 px-2 rounded-md text-sm text-muted-foreground hover:bg-black/[0.03] dark:hover:bg-white/[0.04] w-full">
              <LogOut className="w-4 h-4" /> Sign Out
            </button>
          )}
        </div>
      </aside>

      {/* Content */}
      <div className="flex-1 flex flex-col min-w-0 bg-background shadow-[-0.5px_0_0_var(--border)]">
        <header className="h-[52px] shrink-0 drag-region flex items-center gap-3 px-5 border-b border-border">
          <div ref={setToolbarSlot} className="flex-1 min-w-0 flex items-center" />
          <div className="no-drag relative">
            <Button variant="toolbar" aria-label="Notifications" onClick={() => setShowNotifs(!showNotifs)} className="relative">
              <Bell className="w-4 h-4" />
              {notifications.length > 0 && (
                <span className="absolute top-1 right-1.5 w-1.5 h-1.5 bg-destructive rounded-full" />
              )}
            </Button>
            {showNotifs && (
              <>
                <div className="fixed inset-0 z-40" onMouseDown={() => setShowNotifs(false)} />
                <div className="absolute right-0 top-full mt-2 w-80 z-50 rounded-xl bg-popover backdrop-blur-2xl backdrop-saturate-150 shadow-[0_10px_40px_rgba(0,0,0,0.2),0_0_0_0.5px_rgba(0,0,0,0.15)] dark:shadow-[0_10px_40px_rgba(0,0,0,0.5),0_0_0_0.5px_rgba(255,255,255,0.15)] animate-sheet-in overflow-hidden">
                  <p className="px-4 pt-3 pb-2 text-sm font-semibold">Notifications</p>
                  <div className="max-h-96 overflow-auto pb-1.5">
                    {notifications.length === 0 ? (
                      <p className="px-4 pb-4 pt-2 text-sm text-muted-foreground text-center">No Notifications</p>
                    ) : (
                      notifications.map((n) => (
                        <button key={n.id} type="button" onClick={() => { setShowNotifs(false); navigate(n.link || "/"); }}
                          className="block w-[calc(100%-12px)] text-left mx-1.5 px-2.5 py-2 rounded-lg hover:bg-selection">
                          <p className="text-sm">{n.message}</p>
                          <p className="text-[11px] text-muted-foreground mt-0.5">
                            {new Date(n.scheduledTime).toLocaleString(undefined, { dateStyle: "medium", timeStyle: "short" })}
                          </p>
                        </button>
                      ))
                    )}
                  </div>
                </div>
              </>
            )}
          </div>
        </header>

        <main className="flex-1 overflow-auto">
          <div className={cn("px-7 py-6 mx-auto", location.pathname.startsWith("/problems/") ? "max-w-[1600px]" : "max-w-[1100px]")}>
            <ToolbarSlotContext.Provider value={toolbarSlot}>
              <ErrorBoundary resetKey={location.pathname}>
                <Outlet />
              </ErrorBoundary>
            </ToolbarSlotContext.Provider>
          </div>
        </main>
      </div>

      {isNewProfile && <WelcomeSheet />}
    </div>
  );
}
