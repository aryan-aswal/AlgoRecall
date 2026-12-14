# AlgoRecall

A Mac app for practising data structures and algorithms with spaced repetition. Plan which LeetCode and GeeksforGeeks problems to solve and when, then let AlgoRecall bring each one back for revision at the right time.

Everything runs on your Mac. The app has its own database and server built in, works offline, and needs no account.

**[Download the latest release →](https://github.com/aryan-aswal/AlgoRecall/releases/latest)**

## Features

- **Study plans:** build one step by step, import a dated schedule from a JSON file, or describe what you want and let AI plan it. Each problem comes back for revision on intervals you choose, such as 1, 3, 7, 14 and 30 days.
- **Today:** the problems and revisions due today. Mark them complete or skip them.
- **Problem pages:** the full LeetCode or GeeksforGeeks statement, with examples, constraints, hints, starter code and similar problems. Saved for offline use.
- **Notes:** a Markdown editor for each problem. **Write with AI** turns your own explanation into notes with intuition, approach, complexity and correct code, in one or more languages.
- **Reminders:** a Mac notification 30 minutes before each study session, while AlgoRecall is open or in the Dock.
- **Calendar and analytics:** an activity heatmap, streaks and topic mastery.
- **Coding profiles:** your live LeetCode and GeeksforGeeks stats and solved problems. Read-only.
- **Google Calendar sync:** adds your study sessions to Google Calendar, using your own Google OAuth client.
- **AI of your choice:** Claude, OpenAI or Gemini with your own API key, or Claude Code with your Claude sign-in.

## Install

Requires a Mac with **Apple Silicon** (M1 or later).

1. Download `AlgoRecall-<version>-arm64.dmg` from [Releases](https://github.com/aryan-aswal/AlgoRecall/releases/latest) and open it.
2. Drag **AlgoRecall** into **Applications**.
3. Open AlgoRecall. Because the app isn't notarised by Apple, macOS blocks it the first time.
4. Go to **System Settings → Privacy & Security**, scroll down and click **Open Anyway**.

After that it opens normally and creates your profile automatically.

## Privacy

Your plans, notes and settings are stored only on your Mac, in `~/Library/Application Support/AlgoRecall`. The app talks to the internet only for the features you turn on: LeetCode and GeeksforGeeks (public data), your AI provider, and Google Calendar.

## Build from source

Needs macOS on Apple Silicon, Node.js 20 or later, and Docker (or Maven with JDK 17 or 21).

```sh
./desktop/scripts/build.sh
```

The first run downloads the Java runtime and PostgreSQL that the app bundles (`desktop/scripts/fetch-runtimes.sh`). The DMG is written to `desktop/dist/`.

## Project structure

| Folder | What it is |
|---|---|
| `ui/` | The interface: React, TypeScript, Vite and Tailwind CSS. |
| `server/` | The backend: Java 17 and Spring Boot. Study plans, revisions, reminders, AI, Google Calendar. |
| `desktop/` | The Mac app: Electron. Starts the bundled PostgreSQL 16 and the server, and shows the interface. |
