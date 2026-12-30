---
name: Orbit Workspace
description: Toss-inspired tonal minimal sidebar workspace for university and bootcamp team projects.
colors:
  orbit-blue: "#3182f6"
  orbit-blue-deep: "#1b64da"
  orbit-blue-soft: "#e8f3ff"
  orbit-blue-dark-ink: "#72acff"
  cool-canvas: "#f4f5f7"
  pure-sheet: "#ffffff"
  recessed-surface: "#f2f4f6"
  surface-active: "#e8ebee"
  deep-charcoal: "#191f28"
  slate-body: "#4e5968"
  slate-muted: "#646f7c"
  obsidian-canvas: "#17171c"
  obsidian-sheet: "#202027"
  obsidian-well: "#18181f"
  obsidian-card-elevated: "#272832"
  obsidian-card-selected: "#222c42"
  brand-cobalt-dot: "#0047ff"
  chalk-ink: "#f2f4f6"
  signal-emerald: "#0a7f54"
  signal-amber: "#a65908"
  signal-crimson: "#cf2433"
typography:
  display:
    fontFamily: "Archivo, Pretendard Variable, sans-serif"
    fontSize: "1.75rem"
    fontWeight: 800
    lineHeight: 1.25
    letterSpacing: "-0.025em"
  headline:
    fontFamily: "Pretendard Variable, -apple-system, BlinkMacSystemFont, sans-serif"
    fontSize: "1.375rem"
    fontWeight: 700
    lineHeight: 1.3
    letterSpacing: "-0.02em"
  title:
    fontFamily: "Pretendard Variable, -apple-system, BlinkMacSystemFont, sans-serif"
    fontSize: "1.03125rem"
    fontWeight: 700
    lineHeight: 1.4
    letterSpacing: "-0.02em"
  body:
    fontFamily: "Pretendard Variable, -apple-system, BlinkMacSystemFont, sans-serif"
    fontSize: "0.875rem"
    fontWeight: 400
    lineHeight: 1.55
    letterSpacing: "0em"
  label:
    fontFamily: "JetBrains Mono, ui-monospace, Consolas, monospace"
    fontSize: "0.75rem"
    fontWeight: 600
    lineHeight: 1.35
    letterSpacing: "0em"
rounded:
  sm: "8px"
  md: "12px"
  lg: "16px"
  xl: "18px"
  pill: "999px"
spacing:
  xs: "6px"
  sm: "10px"
  md: "16px"
  lg: "22px"
  xl: "28px"
components:
  button-primary:
    backgroundColor: "{colors.orbit-blue}"
    textColor: "{colors.pure-sheet}"
    rounded: "{rounded.md}"
    padding: "0 15px"
    height: "38px"
  button-primary-hover:
    backgroundColor: "{colors.orbit-blue-deep}"
  button-secondary:
    backgroundColor: "{colors.recessed-surface}"
    textColor: "{colors.deep-charcoal}"
    rounded: "{rounded.md}"
    padding: "0 15px"
    height: "38px"
  sheet:
    backgroundColor: "{colors.pure-sheet}"
    rounded: "{rounded.xl}"
    padding: "22px 24px"
  input-field:
    backgroundColor: "{colors.recessed-surface}"
    textColor: "{colors.deep-charcoal}"
    rounded: "{rounded.md}"
    padding: "9px 13px"
    height: "40px"
  nav-item-active:
    backgroundColor: "{colors.orbit-blue-soft}"
    textColor: "{colors.orbit-blue-deep}"
    rounded: "{rounded.md}"
    padding: "0 11px"
    height: "39px"
---

# Design System: Orbit Workspace

> 참고한 사이트 목록과 적용한 화면: [docs/디자인-레퍼런스.md](docs/디자인-레퍼런스.md)

## Overview

**Creative North Star: "The Tonal Modular Studio"**

Orbit adopts the calm precision of Toss Securities Web (`tossinvest.com`) translated into a continuous team-project workspace for university and bootcamp students. Rather than stacking dark borders, heavy shadows, or decorative accent bars, hierarchy emerges from crisp tonal stepping between cool-wash canvas, pure white modular sheets, and soft recessed surfaces—mirrored in a calibrated Toss-style matte obsidian dark mode for late-night collaboration.

Every Stage 1–3 surface (Home Overview, Kanban Task Board, Real-Time Chat & Polls, Team Cloud, Team Settings, and My Info) lives inside one unified 242px sidebar workspace shell anchored by the user's open-ring `orbit` wordmark and dark squircle app icon. Navigation stays fixed, predictable, and already structured for Stage 4 modules (live coding, meeting room, contribution analytics, and RAG Q&A).

**Key Characteristics:**
- Borderless tonal layering over heavy box outlines or nested card-in-card clutter.
- High-legibility Korean sans-serif typography (`Pretendard Variable`) paired with geometric display numerals (`Archivo`) and strict tabular monospace (`JetBrains Mono`) for issue IDs, file versions, and D-day deadlines.
- Surgical brand blue reserved for active navigation, focus rings, selection outlines, and primary actions.
- Seamless Light and Dark theme polarity persisted per browser via `[data-theme="dark"]`.

## Colors

Orbit uses a cool-neutral surface ramp anchored by a single clear brand blue and restrained semantic accents for urgency, completion, and warnings.

### Primary
- **Orbit Blue** (`orbit-blue`): Primary call-to-action buttons, active orbital satellite dot, focused input borders, selected Kanban card outlines, and progress indicators.
- **Orbit Blue Deep** (`orbit-blue-deep`): Accessible AA link and active label ink on light surfaces, plus primary button hover states.
- **Orbit Blue Soft** (`orbit-blue-soft`): Tinted background for active sidebar items, mention chips, and personal task memos.

### Neutral
- **Cool Canvas** (`cool-canvas`): Primary application viewport ground in Light Mode so pure white sheets stand out effortlessly without harsh outlines.
- **Pure Sheet** (`pure-sheet`): Modular content containers, sidebar surface, modals, and Kanban cards inside recessed lanes.
- **Recessed Surface** (`recessed-surface`): Borderless inputs, secondary buttons, segmented control tracks, and Kanban lane wells.
- **Deep Charcoal** (`deep-charcoal`): Primary heading and body ink in Light Mode—crisp without harsh pure-black glare.
- **Slate Body & Muted** (`slate-body`, `slate-muted`): Secondary descriptions, labels, metadata, and timestamps maintaining ≥4.5:1 AA contrast.
- **Obsidian Canvas, Well & Elevated Cards** (`obsidian-canvas`, `obsidian-sheet`, `obsidian-well`, `obsidian-card-elevated`, `obsidian-card-selected`, `chalk-ink`): Purpose-built dark-mode tonal elevation ramp mirroring `tossinvest.com` dark mode—recessed wells (`#18181f`) sit darker than sheets (`#202027`) while interactive cards (`#272832`) lift crisply brighter above their lanes.

### Semantic
- **Signal Emerald** (`signal-emerald`): Completed tasks, Done Kanban columns, accepted join requests, and healthy WebSocket connection status.
- **Signal Amber** (`signal-amber`): Approaching deadlines (D-2 and closer), reconnecting status, and leader role highlights.
- **Signal Crimson** (`signal-crimson`): Overdue/due-today task pills, unread notification badge, destructive actions, and validation errors. White text on crimson uses `--bad-solid` (`#d92d3b` in both themes); `--bad` turns lighter in dark mode and is for text and dots only.

### Named Rules
**The Tonal Separation Rule.** Separate containers with background tone steps (`cool-canvas` → `pure-sheet` → `recessed-surface`) and generous 16–24px spacing rather than 1px boxed frames on every element.
**The Zero Side-Tab Rule.** Never place decorative 4–5px colored left borders on rounded cards or rows; communicate urgency with soft tinted rows and crisp tabular status pills.

## Typography

**Display Font:** `Archivo` (with `Pretendard Variable`, sans-serif fallback)
**Body Font:** `Pretendard Variable` (with `-apple-system`, `BlinkMacSystemFont`, `Apple SD Gothic Neo`, `Noto Sans KR`, sans-serif fallback)
**Label/Mono Font:** `JetBrains Mono` (with `ui-monospace`, `D2Coding`, `Consolas`, monospace fallback)

**Character:** Crisp Korean neo-grotesk legibility engineered for dense team collaboration, contrasted with bold geometric headings and tabular-aligned numbers so deadlines (`D-9`), completion rates (`68%`), and card IDs (`#14`) align down every vertical scan line.

### Hierarchy
- **Display** (800, 1.25rem–2.375rem, line-height 1.0–1.25): Standalone landing headline, `orbit` geometric wordmark, and tabular KPI numerals (`68%`, `75%`, `D-9`) rendered in `Archivo`.
- **Headline** (700, 1.375rem / 22px, line-height 1.3): Page titles, team headers, and primary metric readouts.
- **Title** (700, 1.03rem / 16.5px, line-height 1.4): Modular sheet section headings and modal titles.
- **Body** (400–600, 0.875rem / 14px, line-height 1.55): Chat messages, task cards, form inputs, and navigation labels with `text-wrap: pretty`.
- **Label** (600, 0.75rem / 12px, line-height 1.35): Metadata, badges, table headers, and monospace issue/version tags with `font-variant-numeric: tabular-nums`.

### Named Rules
**The Tabular Metric Rule.** Every percentage, D-day badge, issue number (`#14`), file size, and timestamp uses `font-variant-numeric: tabular-nums` so numbers never jitter and columns scan cleanly.

## Layout

Authenticated screens run inside a persistent two-column CSS Grid workspace shell (`242px` sticky left sidebar + fluid main workspace column) topped by a `56px` canvas-matched utility bar carrying contextual breadcrumbs, real-time notifications, and primary creation actions.

- **Modular Scroll Pages** (Home Overview, Task Board, Team Management, Team Settings, My Info): Full-width or constrained (`720px`–`1040px`) sheets spaced by a `16px` vertical/grid gap.
- **Full-Viewport Workspace Panels** (Team Chat, Team Cloud): Locked to `calc(100vh - 56px)` inside a single rounded modular sheet (`18px` radius) with internal scrolling panes to prevent double scrollbars.
- **Responsive Reflow:** Below `960px`, the sidebar collapses into an off-canvas slide-over drawer triggered by the topbar menu icon; multi-column overview strips and Kanban layouts stack cleanly without horizontal clipping.

## Elevation & Depth

Orbit uses **tonal elevation first**, backed by whisper-soft ambient shadows only on primary modular sheets and floating popovers. Surfaces stay flat and quiet at rest; crisp inset `1.5px` brand-blue rings highlight selected cards or focused inputs.

### Shadow Vocabulary
- **Sheet Whisper** (`box-shadow: 0 1px 2px rgba(0, 27, 55, 0.045)` light / `0 1px 2px rgba(0, 0, 0, 0.28)` dark): Grounds top-level white/obsidian modular sheets against the canvas.
- **Card Lift** (`box-shadow: 0 1px 3px rgba(0, 27, 55, 0.06)`): Separates interactive task cards and active segmented tabs inside recessed surfaces.
- **Floating Popover** (`box-shadow: 0 14px 36px rgba(0, 27, 55, 0.13)` light / `0 18px 44px rgba(0, 0, 0, 0.5)` dark): Modals, notification center, team switcher dropdown, mention autocomplete, and live notification toasts.

### Named Rules
**The Single-Elevation Rule.** Declare depth once—never combine a heavy dark border with a wide soft shadow on the same surface.

## Shapes

- **Modular Sheets & Modals:** Soft generous corners (`18px`–`22px` radius) establishing Toss-grade approachability.
- **Interactive Controls & Cards:** Balanced medium curves (`10px`–`12px` radius) for buttons, inputs, task cards, and segmented containers.
- **Compact Chips & Badges:** Tight functional tags (`6px`–`8px` radius) for deadlines, file extensions, and versions; full pills (`999px`) reserved strictly for avatars, counters, and progress bars.

## Components

### Buttons
- **Shape:** Gently rounded rectangles (`10px` radius, `38px` default height, `32px` compact `.btn-sm`).
- **Primary:** Solid Orbit Blue fill (`orbit-blue`) with pure white text; darkens cleanly to `orbit-blue-deep` on hover.
- **Secondary / Ghost / Danger:** Borderless recessed neutral fill (`recessed-surface`), transparent ghost with soft hover tint, and soft-crimson danger buttons that invert to solid crimson on hover.

### Inputs / Fields
- **Style:** Borderless recessed surface (`recessed-surface`, `10px` radius, `40px` minimum height) with `1.5px` transparent border reserved for focus.
- **Focus:** Shifts background to pure sheet (`pure-sheet`), activates a `1.5px` Orbit Blue stroke plus a soft `3px` blue focus ring (`--accent-ring`).

### Cards / Containers
- **Corner Style:** `18px` for top-level modular sheets; `12px` for Kanban task cards inside `15px` recessed lanes.
- **Internal Padding:** `22px 24px` on desktop sheets (`18px 16px` on narrow mobile screens).

### Navigation
- **Sidebar:** Fixed `242px` left rail with `orbit` wordmark + Light/Dark switch at top, interactive Team Switcher popover, Stage 1–3 workspace links (active state uses soft blue tint + bold blue ink), quiet upcoming Stage 4 roadmap slots, and compact user profile + logout footer.

### Signature Component: Unified Workspace Shell & Docked Detail Margin
- Switching between Team Overview, Task Board, Chat, Cloud, and Settings preserves the sidebar, team switcher, and real-time notification bell without context loss. On the Task Board, selecting any card opens a non-blocking right-docked detail panel (Plane-style peek, `640px`, no backdrop) over the board instead of a blocking modal; clicking another card swaps it in place, Esc closes it. Card properties use compact `6px` tonal chips with stage/priority line icons from `Icon.jsx` rather than colored pills (see `docs/할일검토.md`).

### Data Pages (Weekly Report, Contribution)
Reference: ReUI Stats · List · Timeline blocks (`reui.io/components`), rebuilt with Orbit tokens.
- **Stat strip, not tile grid:** KPI numbers live in one sheet, split by `1px var(--line)` vertical dividers. Label (13px muted) → `Archivo` numeral (26px) + small badge → one muted foot line. Never tint the whole tile.
- **Color only in small marks:** status color goes in 20px badges (`6px` radius, soft background + same-hue ink), 7px dots, ticks and bar fills. Rows and groups stay neutral; no red/green tinted rows or boxes.
- **Segmented ticks:** one tick per goal (done / missed / pending stripes) instead of a single progress fill.
- **Timeline lists:** status circles joined by a hairline for goal lists; plain hairline-separated rows elsewhere, values right-aligned.
- **One view per fact:** don't show the same score as a hero card, a bar chart and a table. Merge ranking and breakdown into one list row.
- **Charts draw at real pixel size** (measure the container, no `viewBox` stretching) so axis text stays 11.5px.

### Lists & AI Output (Overview, Board header, Calendar, Notifications, Meeting, Chat AI summary)
Same ReUI rules applied to every list screen.
- **Rows stay neutral:** overdue / unread / live rows are never tinted. Separate rows with `1px var(--line)` hairlines; hover is `--surface-subtle`. Status color lives only in the 20px badge, a 7px dot or the icon stroke.
- **Neutral badge = outline:** `inset 0 0 0 1px var(--line-strong)` + muted ink. Soft fill only for warn / bad / good / accent states.
- **No card-in-card:** inside a panel, split areas with one hairline (e.g. calendar | side) instead of bordered cards. A list that needs a frame gets one `1px var(--line-strong)` border around the whole list, not per row.
- **Icons in empty states and rows** sit in a 30–40px outline square with muted ink, never a tinted brand square.
- **AI output reads like a document:** one column of labelled groups (13px title + count), rows with small marks (filled dot = decided, hollow = open). No equal-width tinted tiles, no sparkle icon on buttons; the sparkle may only label an inline AI line.
- **File type icons** come from `components/FileTypeIcon.jsx` (ReUI File Type shape): folded page + extension band, one color per extension family. Use it wherever a file is shown instead of text kind boxes.
- **Drag to move:** cloud files drag onto folder tiles, folder rows, the folder tree and the breadcrumb. Drop target = `--accent-soft` fill + 1.5px accent ring (+3% scale on tiles). OS file drags still mean upload.

## Motion

Reference: DesignBookmark Motion Studies (`designbookmark.com/motion`). Only the motion is borrowed; color, type and shape stay Orbit's.

Motion is defined by **springs (stiffness · damping, mass 1)**, not by durations. CSS uses the same springs pre-sampled into `linear()` easings in `frontend/src/motion/motion.css`:

| Token | Spring | Use |
|---|---|---|
| `--ease-out` | — | short state changes, colors |
| `--ease-fade` / `--dur-fade` | 420 / 32 | opacity, small slides, button press |
| `--ease-soft` / `--dur-soft` | 260 / 24 | popovers, modals, side panel, page content rising in |
| `--ease-settle` / `--dur-settle` | 280 / 22 | landing on a value (toast, caret flip, label roll) |
| `--ease-knob` / `--dur-knob` | 320 / 18 | switch knob bounce |
| `--ease-pop` / `--dur-pop` | 520 / 16 | small icon pop only (copy → check) |
| `--stagger` | 45ms | items entering one after another |

- **Stretchy selection pill:** `.seg`, `.tabs`, `.notif-tabs` and the sidebar `.ws-nav` get one highlight that moves between items. The leading edge uses a stiff spring (620/36) and the trailing edge a soft one (190/19), so it stretches toward the new item and pulls its tail in. `frontend/src/motion/springs.js` finds these containers automatically and sets `--pill-*` variables. No page code changes are needed; a new tab bar using these classes gets it for free.
- **Press:** buttons scale to `0.97` (icon buttons `0.92`) while pressed.
- **Use individual `translate` / `scale` / `rotate` properties** in animations so they never overwrite an element's own `transform`.
- **Copy actions** use `components/CopyButton.jsx` (icon pops to a check, label rolls to "복사됨").
- **Floating toolbar** (meeting room, `MeetingToolbar.jsx`): ported from the transitions.dev community "Snapshot Toolbar". Curve `cubic-bezier(0.22, 1, 0.36, 1)`; menu opens 250ms from bottom-center (0.97 → 1) and closes 150ms; tooltip appears after 80ms and travels between buttons in 160ms; label morph swaps only the changed letters (180ms, 35ms stagger, 2px blur, 3px rise); icon swap scales 0.25 → 1 with 2px blur.
- **Undo toast** (cloud move): rises 14px with fade, 4px blur and 0.96 scale on `--ease-settle`; disappears after 5s.

## Do's and Don'ts

### Do:
- **Do** use semantic CSS custom properties from `frontend/src/index.css` so every new Stage 4 screen automatically supports both Light and Dark mode.
- **Do** draw every UI icon through `frontend/src/components/Icon.jsx` at a uniform `1.8` stroke weight.
- **Do** use `font-variant-numeric: tabular-nums` (`.num` / `.mono`) on all metrics, deadlines, counts, file sizes, and timestamps.
- **Do** keep `prefers-reduced-motion: reduce` respected on all transitions and animations.

### Don't:
- **Don't** add decorative colored `border-left` side-tab stripes to cards, alerts, or task rows.
- **Don't** substitute Unicode emojis for UI icons in headings, buttons, or badges.
- **Don't** nest bordered cards inside cards; use flat tonal rows or recessed wells instead.
- **Don't** introduce purple-to-blue gradients, neon glow effects, or developer-only debug tables into user-facing screens.
