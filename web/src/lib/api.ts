import { isDesktop } from "./desktop";

const API_BASE = import.meta.env.VITE_API_URL || "http://localhost:8080/api";

function getToken(): string | null {
  return localStorage.getItem("token");
}

export function setToken(token: string) {
  localStorage.setItem("token", token);
}

export function clearToken() {
  localStorage.removeItem("token");
}

async function parseErrorText(res: Response): Promise<string> {
  const text = await res.text();
  if (!text) return "";
  try {
    const json = JSON.parse(text);
    if (json.errors && typeof json.errors === "object") {
      return Object.values(json.errors).join("; ");
    }
    if (json.message) return json.message;
    if (json.error) return json.error;
    return text;
  } catch {
    return text;
  }
}

async function fetchAPI<T>(path: string, options: RequestInit = {}): Promise<T> {
  const token = getToken();
  const headers: Record<string, string> = {
    "Content-Type": "application/json",
    ...(options.headers as Record<string, string>),
  };
  if (token) headers["Authorization"] = `Bearer ${token}`;

  const res = await fetch(`${API_BASE}${path}`, { ...options, headers });

  if (res.status === 401) {
    const isAuth = path === "/auth/login" || path === "/auth/register";
    if (!isAuth) {
      clearToken();
      if (!isDesktop) {
        window.location.href = "/login";
      } else if (Date.now() - Number(sessionStorage.getItem("reauthAt") || 0) > 10000) {
        // The desktop app signs in automatically; reload to get a fresh session.
        sessionStorage.setItem("reauthAt", String(Date.now()));
        window.location.reload();
      }
    }
    throw new Error(await parseErrorText(res) || "Unauthorized");
  }

  if (!res.ok) {
    throw new Error(await parseErrorText(res) || `API error: ${res.status}`);
  }

  if (res.status === 204) return {} as T;
  return res.json();
}

// ─── Auth ───
export async function login(username: string, password: string) {
  const data = await fetchAPI<{ token: string; username: string; email: string }>("/auth/login", {
    method: "POST",
    body: JSON.stringify({ username, password }),
  });
  setToken(data.token);
  return data;
}

export async function register(username: string, email: string, password: string, phoneNumber?: string) {
  const data = await fetchAPI<{ token: string; username: string; email: string }>("/auth/register", {
    method: "POST",
    body: JSON.stringify({ username, email, password, phoneNumber }),
  });
  setToken(data.token);
  return data;
}

export interface Profile {
  id: number;
  username: string;
  email: string;
  phoneNumber: string | null;
  displayName: string | null;
  avatarColor: string | null;
  createdAt: string;
}

export async function getProfile() {
  return fetchAPI<Profile>("/auth/profile");
}

export async function updateProfile(data: {
  displayName?: string;
  email?: string;
  phoneNumber?: string;
  avatarColor?: string;
}) {
  return fetchAPI<Profile>("/users/me", { method: "PUT", body: JSON.stringify(data) });
}

// ─── Dashboard ───
export interface DashboardProblem {
  id: number;
  revisionScheduleId: number | null;
  name: string;
  url: string | null;
  platform: string;
  difficulty: string;
  tags: string[];
  time: string;
  isNew: boolean;
  solved: boolean;
  skipped: boolean;
  studyPlanProblemId: number | null;
}

export interface DashboardRevision {
  id: number;
  revisionScheduleId: number;
  name: string;
  url: string | null;
  platform: string;
  difficulty: string;
  tags: string[];
  revision: string;
  time: string;
  overdue: boolean;
  solved: boolean;
  skipped: boolean;
}

export interface DashboardData {
  problemsSolved: number;
  revisionStreak: number;
  completionRate: number;
  todayProblems: DashboardProblem[];
  revisionTasks: DashboardRevision[];
}

export async function getDashboard() {
  return fetchAPI<DashboardData>("/dashboard/today");
}

// ─── Library / Problems ───
export interface LibraryProblem {
  id: number;
  name: string;
  platform: string;
  difficulty: string;
  topics: string[];
  dateSolved: string;
  nextRevision: string;
  status: string;
  revisionsCompleted: number;
  totalRevisions: number;
  url: string | null;
}

export async function getLibrary(params?: Record<string, string>) {
  const qs = params ? "?" + new URLSearchParams(params).toString() : "";
  return fetchAPI<LibraryProblem[]>(`/problems/library${qs}`);
}

export interface BrowseProblem {
  id: number;
  title: string;
  problemNumber: number;
  url: string | null;
  platform: string;
  difficulty: string;
  topicTags: string;
}

// The server serializes pages as { content, page: { size, number, totalElements, totalPages } }.
export interface BrowsePage {
  content: BrowseProblem[];
  page: {
    size: number;
    number: number;
    totalElements: number;
    totalPages: number;
  };
}

export async function browseProblems(params?: Record<string, string>) {
  const qs = params ? "?" + new URLSearchParams(params).toString() : "";
  return fetchAPI<BrowsePage>(`/problems/browse${qs}`);
}

export async function getTopics() {
  return fetchAPI<string[]>("/problems/topics");
}

export async function createProblem(data: {
  title: string;
  platform: string;
  difficulty: string;
  url?: string;
  topicTags?: string;
}) {
  return fetchAPI<{ id: number }>("/problems", { method: "POST", body: JSON.stringify(data) });
}

// ─── Study Plans ───
export interface StudyPlan {
  id: number;
  name: string;
  description: string;
  problems: StudyPlanProblemResponse[];
  revisionIntervals: number[] | null;
  reminderTime: string | null;
}

export interface StudyPlanProblemResponse {
  id: number;
  title: string;
  problemNumber: number | null;
  url: string | null;
  platform: string;
  difficulty: string;
  topicTags: string | null;
  dateAdded: string | null;
  studyPlanProblemId?: number;
  scheduledDate?: string | null;
  completedRevisions?: number;
  totalRevisions?: number;
  started?: boolean;
  nextRevisionDate?: string | null;
}

export async function getStudyPlans() {
  return fetchAPI<StudyPlan[]>("/study-plans");
}

export async function createStudyPlan(data: {
  name: string;
  description?: string;
  problemIds: number[];
  revisionIntervals: number[];
  reminderTime?: string;
}) {
  return fetchAPI<StudyPlan>("/study-plans", { method: "POST", body: JSON.stringify(data) });
}

export async function updateStudyPlan(id: number, data: {
  name?: string;
  description?: string;
  reminderTime?: string;
  revisionIntervals?: number[];
}) {
  return fetchAPI<StudyPlan>(`/study-plans/${id}`, { method: "PUT", body: JSON.stringify(data) });
}

export async function deleteStudyPlan(id: number) {
  return fetchAPI<void>(`/study-plans/${id}`, { method: "DELETE" });
}

/** Takes the catalog problem id (not the plan-entry id). */
export async function removeProblemFromPlan(planId: number, problemId: number) {
  return fetchAPI<void>(`/study-plans/${planId}/problems/${problemId}`, { method: "DELETE" });
}

export async function moveProblemDate(planId: number, sppId: number, date: string) {
  return fetchAPI<StudyPlan>(`/study-plans/${planId}/problems/${sppId}`, { method: "PATCH", body: JSON.stringify({ date }) });
}

export async function addProblemsToPlan(planId: number, problems: { problemId: number; date?: string }[]) {
  return fetchAPI<{ plan: StudyPlan; skipped: { problemId: number; reason: string }[] }>(
    `/study-plans/${planId}/problems/batch`, { method: "POST", body: JSON.stringify({ problems }) });
}

// ─── Plan import (JSON) ───
export type ImportProblemRef =
  | { id: number }
  | { url: string }
  | { platform: string; number: number }
  | { platform?: string; title: string };

export interface ImportPlan {
  version: 1;
  name: string;
  description?: string;
  reminderTime?: string;
  revisionIntervals?: number[];
  schedule: { date: string; problems: ImportProblemRef[] }[];
}

export interface ImportPreview {
  name: string;
  description: string | null;
  reminderTime: string | null;
  revisionIntervals: number[];
  days: { date: string; problems: { ref: ImportProblemRef; problem: BrowseProblem | null; error: string | null; duplicate?: boolean }[] }[];
  totalProblems: number;
  duplicateProblems?: number;
  resolvedProblems: number;
  unresolvedProblems: number;
  firstDate: string | null;
  lastDate: string | null;
  warnings: string[];
  errors: string[];
}

export async function previewImport(plan: unknown) {
  return fetchAPI<ImportPreview>("/study-plans/import/preview", { method: "POST", body: JSON.stringify(plan) });
}

export async function importPlan(plan: unknown, skipUnresolved: boolean) {
  return fetchAPI<StudyPlan>(`/study-plans/import?skipUnresolved=${skipUnresolved}`, { method: "POST", body: JSON.stringify(plan) });
}

// ─── AI ───
export async function generateAiPlan(prompt: string, startDate?: string) {
  return fetchAPI<{ plan: ImportPlan; summary: string; warnings: string[] }>(
    "/ai/study-plan", { method: "POST", body: JSON.stringify({ prompt, startDate }) });
}

export type AiProviderId = "claude" | "openai" | "gemini" | "claude-code";

export interface AiProvider {
  id: AiProviderId;
  name: string;
  defaultModel: string;
  models: { id: string; label: string; description?: string }[];
  keyUrl: string;
  keyPrefix?: string;
  defaultBaseUrl: string | null;
  note?: string;
  requiresKey?: boolean;
}

export async function getClaudeCodeStatus() {
  return fetchAPI<{ found: boolean; path: string | null; version: string | null; error: string | null }>("/ai/claude-code/status");
}

export async function getAiProviders() {
  return fetchAPI<AiProvider[]>("/ai/providers");
}

/** Tests the saved AI settings, or the given (unsaved) ones. */
export async function testAi(config?: { provider?: AiProviderId; apiKey?: string; model?: string; baseUrl?: string; cliPath?: string }) {
  return fetchAPI<{ ok: boolean; provider: string; model: string }>("/ai/test", {
    method: "POST", body: JSON.stringify(config ?? {}),
  });
}

export async function addProblemToStudyPlan(planId: number, data: {
  platform: string;
  problemNumber: number;
  revisionIntervals: number[];
}) {
  return fetchAPI<StudyPlan>(`/study-plans/${planId}/problems`, { method: "POST", body: JSON.stringify(data) });
}

// ─── Revisions ───
export async function completeRevision(id: number) {
  return fetchAPI(`/revisions/${id}/complete`, { method: "PATCH" });
}

export async function skipRevision(id: number) {
  return fetchAPI(`/revisions/${id}/skip`, { method: "PATCH" });
}

export async function completeByStudyPlanProblem(sppId: number) {
  return fetchAPI(`/revisions/study-plan-problem/${sppId}/complete`, { method: "PATCH" });
}

export async function skipByStudyPlanProblem(sppId: number) {
  return fetchAPI(`/revisions/study-plan-problem/${sppId}/skip`, { method: "PATCH" });
}

// ─── Calendar ───
export interface CalendarEvent {
  id: number;
  name: string;
  platform: string;
  difficulty: string;
  time: string;
  revision: number;
  totalRevisions: number;
  url: string | null;
  status: string;
  type: string;
}

export interface CalendarData {
  month: number;
  year: number;
  events: Record<string, CalendarEvent[]>;
}

export async function getCalendarRevisions(month: number, year: number) {
  return fetchAPI<CalendarData>(`/calendar/revisions?month=${month}&year=${year}`);
}

export async function authorizeCalendar(code: string) {
  return fetchAPI<{ message: string }>("/calendar/authorize", {
    method: "POST",
    body: JSON.stringify({ code, redirectUri: "postmessage" }),
  });
}

export async function startCalendarOAuth() {
  return fetchAPI<{ url: string }>("/calendar/oauth/start");
}

export async function getCalendarStatus() {
  return fetchAPI<{ connected: boolean; calendarSync: boolean }>("/calendar/status");
}

export interface CalendarCredentials { configured: boolean; clientId: string | null; secretHint: string | null; redirectUri: string }

export async function getCalendarCredentials() {
  return fetchAPI<CalendarCredentials>("/calendar/credentials");
}

export async function saveCalendarCredentials(clientId: string, clientSecret: string) {
  return fetchAPI<CalendarCredentials>("/calendar/credentials", { method: "PUT", body: JSON.stringify({ clientId, clientSecret }) });
}

export async function clearCalendarCredentials() {
  return fetchAPI<CalendarCredentials>("/calendar/credentials", { method: "DELETE" });
}

export async function disconnectCalendar() {
  return fetchAPI<{ message: string }>("/calendar/disconnect", { method: "POST" });
}

// ─── Analytics ───
export interface AnalyticsProgress {
  totalProblemsSolved: number;
  totalRevisions: number;
  completedRevisions: number;
  skippedRevisions: number;
  pendingRevisions: number;
  completionRate: number;
}

export interface TopicMastery {
  topics: { topic: string; solvedCount: number; totalCount: number }[];
}

export interface StreakData {
  currentStreak: number;
  longestStreak: number;
  lastActiveDate: string;
}

export async function getAnalyticsProgress() {
  return fetchAPI<AnalyticsProgress>("/analytics/progress");
}

export async function getAnalyticsTopicMastery() {
  return fetchAPI<TopicMastery>("/analytics/topic-mastery");
}

export async function getAnalyticsStreak() {
  return fetchAPI<StreakData>("/analytics/streak");
}

// ─── Notifications ───
export interface Notification {
  id: number;
  message: string;
  type: string;
  link: string;
  sent: boolean;
  scheduledTime: string;
  createdAt: string;
}

export async function getNotifications() {
  return fetchAPI<Notification[]>("/notifications");
}

// ─── Settings ───
export interface Settings {
  username: string;
  email: string;
  phoneNumber: string | null;
  pushNotifications: boolean;
  calendarSync: boolean;
  darkMode: boolean;
  newProblemDuration: number;
  revisionDuration: number;
  googleCalendarConnected: boolean;
  aiProvider?: AiProviderId;
  aiModel?: string | null;
  aiBaseUrl?: string | null;
  aiConfigured?: boolean;
  aiKeyHint?: string | null;
  aiCliPath?: string | null;
}

export type SettingsUpdate = Partial<Omit<Settings, "aiConfigured" | "aiKeyHint">> & { aiApiKey?: string };

export async function getSettings() {
  return fetchAPI<Settings>("/users/settings");
}

export async function updateSettings(data: SettingsUpdate) {
  return fetchAPI<Settings>("/users/settings", { method: "PUT", body: JSON.stringify(data) });
}

// ─── Coding profiles (LeetCode / GeeksforGeeks) ───
export interface ProfileLinks {
  leetcode: { username: string | null; sessionSet: boolean };
  gfg: { handle: string | null };
  lastSyncAt: string | null;
  lastSyncError: string | null;
}

export interface SolvedCounts { ALL: number; EASY: number; MEDIUM: number; HARD: number }

export interface ProfileStats {
  leetcode: null | {
    username: string; ranking: number | null; avatarUrl: string | null; solved: SolvedCounts;
    streak: number | null; totalActiveDays: number | null; recent: { title: string; slug: string; solvedAt: string }[];
  };
  gfg: null | { handle: string; name: string | null; avatarUrl: string | null; score: number | null; solved: SolvedCounts; longestStreak: number | null };
  errors: { leetcode?: string; gfg?: string };
}

export interface HistoryResponse {
  platform: "LEETCODE" | "GFG";
  complete: boolean;
  note: string | null;
  problems: { problem: BrowseProblem; solvedAt: string | null; inPlan: boolean }[];
  unmatched: number;
}

export async function getProfiles() {
  return fetchAPI<ProfileLinks>("/profiles");
}

export async function updateProfiles(data: { leetcodeUsername?: string; gfgHandle?: string; leetcodeSession?: string }) {
  return fetchAPI<ProfileLinks>("/profiles", { method: "PUT", body: JSON.stringify(data) });
}

/** refresh=true skips the server's cache and fetches live data from LeetCode / GfG. */
export async function getProfileStats(refresh = false) {
  return fetchAPI<ProfileStats>(`/profiles/stats${refresh ? "?refresh=true" : ""}`);
}


export async function getSolvedHistory(platform: "LEETCODE" | "GFG", refresh = false) {
  return fetchAPI<HistoryResponse>(`/profiles/history?platform=${platform}${refresh ? "&refresh=true" : ""}`);
}




// ─── Problem detail & notes ───
export interface ProblemContent {
  source: "LEETCODE" | "GFG";
  number: string | null;
  title: string | null;
  difficulty: string | null;
  html: string | null;
  topics: string[];
  companies: string[];
  hints: string[];
  stats: { likes: number | null; dislikes: number | null; accepted: string | null; submissions: string | null; acceptanceRate: string | null } | null;
  similar: { title: string; slug: string | null; difficulty: string | null; url: string | null; problemId: number | null }[];
  snippets: { lang: string; langSlug: string; code: string }[];
  exampleTestcases: string[];
  inputFormat: string | null;
  constraints: string | null;
  expectedTime: string | null;
  expectedSpace: string | null;
  minutesToSolve: number | null;
  articles: string[];
  problemType: string | null;
  paidOnly: boolean;
  author: string | null;
}

export interface ProblemAttempt {
  id: number;
  revisionNumber: number;
  scheduledDate: string;
  status: "PENDING" | "COMPLETED" | "SKIPPED";
  completedAt: string | null;
  planName: string | null;
}

export interface ProblemDetail {
  problem: { id: number; title: string; problemNumber: number | null; url: string | null; platform: string; difficulty: string; topicTags: string | null };
  content: ProblemContent | null;
  fetchedAt: string | null;
  stale: boolean;
  contentError: string | null;
  schedule: ProblemAttempt[];
}

export interface ProblemNote { content: string; updatedAt: string | null }

export async function getProblemDetail(id: number, refresh = false) {
  return fetchAPI<ProblemDetail>(`/problems/${id}/detail${refresh ? "?refresh=true" : ""}`);
}

export async function getProblemNote(id: number) {
  return fetchAPI<ProblemNote>(`/problems/${id}/note`);
}

export async function saveProblemNote(id: number, content: string) {
  return fetchAPI<ProblemNote>(`/problems/${id}/note`, { method: "PUT", body: JSON.stringify({ content }) });
}

export async function generateProblemNote(id: number, data: { explanation: string; languages: string[]; currentNotes?: string }) {
  return fetchAPI<{ markdown: string }>(`/problems/${id}/note/generate`, { method: "POST", body: JSON.stringify(data) });
}
