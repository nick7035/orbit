# Product

<!-- impeccable:product-schema 1 -->

## Platform

web

## Users

- University students working on group assignments, graduation capstones, and competitions.
- Bootcamp and academy trainees collaborating on team development projects.
- Both technical (dev) and non-technical (general assignment/competition) student teams working across daytime study sessions (campus, cafes) and late-night work sessions.

## Product Purpose

Orbit is an all-in-one collaboration workspace tailored specifically to short-cycle student and academy team projects. It solves the fragmentation of KakaoTalk + Google Drive + scattered polls + invisible task ownership by unifying team chat, inline polls, team cloud storage, template-driven kanban boards, real-time notifications, progress dashboards, and AI chat-to-task extraction in one structured workspace.

## Positioning

Unlike general-purpose tools (Slack, Notion, Jira) that require heavy setup and separate task/file/chat tools, Orbit gives a team an immediately usable fixed workspace seeded from project templates (조별 과제, 개발 프로젝트, 공모전, 빈 템플릿), connects chat directly to polls/files/tasks, and uses AI to summarize unread discussions and suggest task cards with human confirmation.

## Operating Context

- **Current Scope (Stages 1–3 implemented):**
  - Stage 1: Email/password signup & JWT login, My Info (`/me`), 3-step team creation with templates (`/teams/new`), team list & management (`/teams`), fixed team join link & join requests (`/join/:slug`, `/teams/:teamId/settings`).
  - Stage 2: Kanban task board (`/teams/:teamId/board`), real-time WebSocket team chat with channels, mentions, search (`/teams/:teamId/chat`), inline chat polls, team cloud with folder tree, drag-and-drop upload (up to 2GB), file preview, version history, and trash (`/teams/:teamId/cloud`).
  - Stage 3: Real-time notification center (tabs, unread count, toast, deep links), team & home overview dashboard (progress, due-soon tasks, my tasks, final deadline, recent files), and AI chat summary + task suggestion modal.
- **Upcoming Stage 4 (must leave clean navigation architecture room for expansion):**
  - Document-based Q&A (RAG), member contribution visualization, weekly report, live collaborative coding editor, GitHub integration, screen-share/voice meeting room, and companion mobile app.
- **Frontend Redesign Scope:**
  - Unify all screens into one cohesive workspace shell with persistent team navigation and team switcher.
  - Clean up development/test-only UI on Home (`HealthCard`, `Signup` test card, `TeamDbTables` debug views, tech stack subtitle) and provide a proper dedicated signup/auth flow.

## Capabilities and Constraints

- Stack: React 19, Vite 8, React Router 7, `@stomp/stompjs`, custom CSS (no Tailwind/MUI currently), Spring Boot 4.1 REST + STOMP WebSocket backend (`/api/...`), PostgreSQL 18, FastAPI AI server.
- All existing API endpoints, routes, real-time WebSocket notifications/chat, and permissions (LEADER / MANAGER / MEMBER) must keep working seamlessly.
- Primary UI language is Korean (`lang="ko"`).
- AI actions only suggest; users confirm before creating tasks on the board.
- Stage 4 features are not yet implemented on the backend and must not be fabricated as working data (navigation architecture may reserve space cleanly without fake functional claims).

## Brand Commitments

- **Name:** `orbit` (lowercase geometric wordmark) / Orbit.
- **Approved Logo Asset (binding):** Vectorized in `frontend/public/orbit.svg` and `frontend/src/components/OrbitLogo.jsx` from the team-provided brand logo:
  - Symbol: A tilted open elliptical orbit ring (rising bottom-left to top-right) in deep ink black with a single vivid cobalt blue satellite dot positioned cleanly in the upper-right opening.
  - Wordmark: Bold geometric lowercase `orbit` in deep ink black paired with the symbol.
  - App Icon variant: Deep matte black rounded squircle containing the open orbit ring in crisp off-white and the single cobalt blue satellite dot.
- Visual identity must harmonize with this exact logo mark and its ink-black + electric-cobalt + clean neutral signature.
- **Confirmed UI/UX Craft Reference (binding):** **Toss / Toss Securities Web (`https://www.tossinvest.com/`)** — ultra-clean tonal elevation (`#FFFFFF` / `#F2F4F6` in light, `#17171C` / `#202027` in dark) instead of noisy borders or heavy shadows, generous breathing room, crisp Korean sans-serif hierarchy (`Pretendard Variable` + tabular numerals), restrained blue primary action, clear semantic status accents without AI-slop clichés, and seamless Light/Dark mode support.

## Evidence on Hand

- Project docs: `README.md`, `docs/erd/`.
- Existing Stage 1–3 React codebase under `frontend/src/`.
- Brand logo assets (`frontend/public/orbit.svg`, `frontend/src/components/OrbitLogo.jsx`).
- No fabricated metrics, testimonials, or fake Stage 4 live data.

## Product Principles

1. **One continuous workspace:** Switching between Dashboard, Task Board, Chat, Cloud, and Settings never breaks shell context or hides the team switcher.
2. **Urgency without noise:** Deadlines, unread mentions, and progress are legible at a glance through calm typographic hierarchy and disciplined semantic color rather than flashing borders or nested card clutter.
3. **Zero-setup clarity for every student:** Both dev capstone teams and non-dev group-assignment teams understand where everything lives within seconds.
4. **Human-confirmed AI integration:** AI summaries and extracted task suggestions feel native to the team's workflow—not a gimmicky glowing overlay.
5. **Ready for Stage 4 growth:** Navigation and layout primitives scale cleanly when live coding, GitHub, meeting room, contribution analytics, and RAG Q&A arrive.

## Accessibility & Inclusion

- WCAG AA contrast (≥4.5:1 body text, ≥3:1 large text and interactive controls).
- Clear keyboard focus rings, full `prefers-reduced-motion` support, and comfortable Korean typography readability across desktop and narrow viewports.
